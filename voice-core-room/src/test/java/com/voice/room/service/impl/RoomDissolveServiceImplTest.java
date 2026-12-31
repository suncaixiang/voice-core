package com.voice.room.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.dao.RoomBlacklistMapper;
import com.voice.room.dao.RoomDissolveRequestMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dao.RoomFollowMapper;
import com.voice.user.model.AccountCancelledEvent;
import com.voice.room.dao.RoomOperationLogMapper;
import com.voice.room.enums.RoomDissolveReviewStatus;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomDissolveQuery;
import com.voice.room.model.RoomSessionView;
import com.voice.room.model.command.RoomDissolveReviewCommand;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.user.manager.CommittedTasks;
import com.zaxxer.hikari.HikariDataSource;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static com.voice.room.enums.RoomDissolveReviewStatus.APPROVED;
import static com.voice.room.enums.RoomDissolveReviewStatus.PENDING;
import static com.voice.room.enums.RoomDissolveReviewStatus.REJECTED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.util.ReflectionTestUtils.setField;

/**
 * 用真实 Mapper 和独立事务验证申请、审核、到期和直接解散之间的竞争。
 *
 * @author scx
 */
class RoomDissolveServiceImplTest {
    /** 房主已确认的会话。 */
    private static final RoomSessionCommand OWNER =
            new RoomSessionCommand("0123456", "01234567", "login", "sid", "REGULAR", "NORMAL");
    /** 每个用例独立的内存库。 */
    private final HikariDataSource pool = new HikariDataSource();
    /** 校验实际持久化结果。 */
    private JdbcTemplate sql;
    /** 每个请求独立事务。 */
    private TransactionTemplate tx;
    /** 申请及审核。 */
    private final RoomDissolveServiceImpl service = new RoomDissolveServiceImpl();
    /** 后台直接解散。 */
    private final RoomServiceImpl rooms = new RoomServiceImpl();
    /** 观察提交后关闭准入及广播的时机。 */
    private final RoomCleanupStore cleanup = mock(RoomCleanupStore.class);
    /** 验证解散前后按房主查询到的有效房间。 */
    private RoomInfoMapper info;
    /** 注销和原有审核共用同一套房间表及事务。 */
    private RoomAccountCancellationListener cancellation;
    /** 观察管理员缓存清理。 */
    private final RoomRoleCache roles = mock(RoomRoleCache.class);
    /** 观察撤权通知。 */
    private final RoomEventPublisher publisher = mock(RoomEventPublisher.class);
    /** 查看最新申请。 */
    private RoomDissolveRequestMapper requests;

    /** 准备含管理员、黑名单的有效房间。 */
    @BeforeEach
    void setup() {
        pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        tx = new TransactionTemplate(new JdbcTransactionManager(pool));
        sql = new JdbcTemplate(pool);
        sql.execute("""
                CREATE TABLE room_info(id BIGINT PRIMARY KEY, room_no CHAR(7) UNIQUE, owner_user_id CHAR(8),
                  room_name VARCHAR(30), status VARCHAR(16), close_pending INT DEFAULT 0,
                  close_retry_at TIMESTAMP, dissolved_at TIMESTAMP)
                """);
        sql.execute("""
                CREATE TABLE room_dissolve_request(id BIGINT AUTO_INCREMENT PRIMARY KEY, room_no CHAR(7),
                  applicant_user_id CHAR(8), review_status VARCHAR(20) DEFAULT 'PENDING', expire_time TIMESTAMP,
                  reviewer_id BIGINT, review_remark VARCHAR(500), reviewed_at TIMESTAMP,
                  created TIMESTAMP DEFAULT CURRENT_TIMESTAMP, modified TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                  ON UPDATE CURRENT_TIMESTAMP)
                """);
        sql.execute("""
                CREATE TABLE room_operation_log(room_no CHAR(7), operator_type VARCHAR(16), operator_user_id CHAR(8),
                  operator_admin_id BIGINT, operator_role VARCHAR(16), operation_type VARCHAR(32),
                  before_data TEXT, after_data TEXT)
                """);
        sql.execute("CREATE TABLE room_admin(room_no CHAR(7), user_id CHAR(8))");
        sql.execute("CREATE TABLE room_follow(room_no CHAR(7), user_id CHAR(8))");
        sql.execute("CREATE TABLE room_blacklist(room_no CHAR(7))");
        sql.update("INSERT INTO room_info(id,room_no,owner_user_id,room_name,status) "
                + "VALUES (1,'0123456','01234567','Talk','ACTIVE')");
        sql.update("INSERT INTO room_admin VALUES ('0123456','87654321')");
        sql.update("INSERT INTO room_blacklist VALUES ('0123456')");
        wireServices();
    }

    /** 仅替换 Redis 会话和关闭通知，数据库操作使用真实事务。 */
    private void wireServices() {
        var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
        config.setMapUnderscoreToCamelCase(true);
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.H2));
        config.addInterceptor(interceptor);
        config.addMapper(RoomInfoMapper.class);
        config.addMapper(RoomDissolveRequestMapper.class);
        config.addMapper(RoomOperationLogMapper.class);
        config.addMapper(RoomAdminMapper.class);
        config.addMapper(RoomFollowMapper.class);
        config.addMapper(RoomBlacklistMapper.class);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        info = session.getMapper(RoomInfoMapper.class);
        requests = session.getMapper(RoomDissolveRequestMapper.class);
        var history = new RoomOperationLogService();
        setField(history, "logs", session.getMapper(RoomOperationLogMapper.class));
        setField(history, "json", new ObjectMapper());
        var lifecycle = new RoomLifecycleServiceImpl();
        setField(lifecycle, "rooms", info);
        setField(lifecycle, "blocks", session.getMapper(RoomBlacklistMapper.class));
        setField(lifecycle, "relations", session.getMapper(RoomAdminMapper.class));
        setField(lifecycle, "cleanupStore", cleanup);
        setField(lifecycle, "tasks", mock(CommittedTasks.class));
        var snapshot = new RoomMemberSnapshot();
        setField(snapshot, "rooms", info);
        var store = mock(RoomSessionStore.class);
        when(store.verify(OWNER.roomNo(), OWNER)).thenReturn(
                new RoomSessionView(OWNER.roomNo(), "sid", RoomRole.OWNER, true, 1, 1, 1, null, null, null, null));
        var access = new RoomAccessPolicy();
        setField(access, "sessionStore", store);
        setField(service, "access", access);
        setField(service, "snapshot", snapshot);
        setField(service, "userTransactionManager", tx.getTransactionManager());
        setField(service, "rooms", info);
        setField(service, "requests", requests);
        setField(service, "history", history);
        setField(service, "lifecycle", lifecycle);
        setField(rooms, "rooms", info);
        setField(rooms, "dissolveRequests", requests);
        setField(rooms, "history", history);
        setField(rooms, "lifecycle", lifecycle);
        cancellation = new RoomAccountCancellationListener(info, requests, session.getMapper(RoomAdminMapper.class),
                session.getMapper(RoomFollowMapper.class), lifecycle, roles, history, publisher);
    }

    /** 关闭独立数据库。 */
    @AfterEach
    void close() {
        pool.close();
    }

    /** 只能创建一个待审申请，拒绝后可以重提，旧申请不可再次审批。 */
    @Test
    void concurrentApplyAndResubmitAfterRejection() throws Exception {
        assertEquals(1, race(this::apply, this::apply));
        var query = new RoomDissolveQuery();
        query.setReviewStatus(PENDING);
        query.setRoomNo(OWNER.roomNo());
        var page = service.page(query);
        assertEquals(1, page.total());
        var first = page.items().getFirst();
        assertEquals("Talk", first.getRoomName());
        assertEquals(OWNER.userId(), first.getApplicantUserId());
        assertEquals(first.getCreated().plusHours(48), first.getExpireTime());
        assertEquals(PENDING, first.getReviewStatus());
        assertOpen();
        review(first.getId(), REJECTED);
        assertEquals(REJECTED, requests.latest(OWNER.roomNo()).getReviewStatus());
        assertEquals(0, service.page(query).total());
        apply();
        assertEquals(ErrorCode.CONFLICT, assertThrows(BizException.class,
                () -> review(first.getId(), APPROVED)).errorCode());
        assertEquals(PENDING, requests.latest(OWNER.roomNo()).getReviewStatus());
        query.setReviewStatus(REJECTED);
        var result = service.page(query).items().getFirst();
        assertEquals(42L, result.getReviewerId());
        assertEquals("处理意见", result.getReviewRemark());
        assertNotNull(result.getReviewedAt());
        assertOpen();
    }

    /** 审批回滚不能清人或广播，重新审批只解散一次。 */
    @Test
    void manualReviewRollsBackWithRoomAndHistory() throws Exception {
        apply();
        long id = requests.pendingId(OWNER.roomNo());
        assertEquals(ErrorCode.BAD_REQUEST, assertThrows(BizException.class,
                () -> review(id, RoomDissolveReviewStatus.AUTO_APPROVED)).errorCode());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class, () -> review(id + 1, APPROVED)).errorCode());
        tx.executeWithoutResult(status -> {
            service.review(new RoomDissolveReviewCommand(id, APPROVED, 42L, null));
            verify(cleanup, never()).beginClose(OWNER.roomNo());
            status.setRollbackOnly();
        });
        assertEquals(PENDING, requests.latest(OWNER.roomNo()).getReviewStatus());
        assertOpen();
        assertEquals(1, race(() -> review(id, APPROVED), () -> review(id, APPROVED)));
        assertEquals(APPROVED, requests.latest(OWNER.roomNo()).getReviewStatus());
        assertClosed("ADMIN");
    }

    /** 已到期申请不可拒绝，两个扫描节点只会关闭一次。 */
    @Test
    void expiryWinsOverLateReview() throws Exception {
        apply();
        long id = requests.pendingId(OWNER.roomNo());
        service.processExpired();
        assertOpen();
        sql.update("UPDATE room_dissolve_request SET expire_time = CURRENT_TIMESTAMP WHERE id = ?", id);
        assertEquals(ErrorCode.CONFLICT, assertThrows(BizException.class, () -> review(id, REJECTED)).errorCode());
        race(service::processExpired, service::processExpired);
        var row = service.page(new RoomDissolveQuery()).items().getFirst();
        assertEquals(RoomDissolveReviewStatus.AUTO_APPROVED, row.getReviewStatus());
        assertEquals(row.getReviewStatus().getSystemRemark(), row.getReviewRemark());
        assertNull(row.getReviewerId());
        assertClosed("SYSTEM");
    }

    /** 单条申请在写最后一条操作记录时失败，不能提前清人，也不能阻塞同批其他房间。 */
    @Test
    void retriesOnlyFailedRoomAfterPartialBatchFailure() {
        apply();
        sql.update("UPDATE room_dissolve_request SET expire_time = TIMESTAMPADD(HOUR,-1,CURRENT_TIMESTAMP) WHERE room_no = ?",
                OWNER.roomNo());
        sql.update("INSERT INTO room_info(id,room_no,owner_user_id,room_name,status) "
                + "VALUES (2,'0123457','01234568','Music','ACTIVE')");
        sql.update("INSERT INTO room_dissolve_request(room_no,applicant_user_id,expire_time) "
                + "VALUES ('0123457','01234568',CURRENT_TIMESTAMP)");
        // 只在本次内存库里模拟首个房间的日志写入失败，覆盖关闭回调已经登记的情况。
        sql.execute("ALTER TABLE room_operation_log ADD CONSTRAINT fail_first_log "
                + "CHECK (room_no <> '0123456' OR operation_type <> 'DISSOLVE')");
        service.processExpired();
        assertEquals(PENDING, requests.latest(OWNER.roomNo()).getReviewStatus());
        assertEquals("ACTIVE", sql.queryForObject("SELECT status FROM room_info WHERE room_no = ?",
                String.class, OWNER.roomNo()));
        verify(cleanup, never()).beginClose(OWNER.roomNo());
        assertEquals(RoomDissolveReviewStatus.AUTO_APPROVED, requests.latest("0123457").getReviewStatus());
        verify(cleanup).beginClose("0123457");

        // 故障恢复后，下一轮只重试之前回滚的房间。
        sql.execute("ALTER TABLE room_operation_log DROP CONSTRAINT fail_first_log");
        service.processExpired();
        assertEquals(RoomDissolveReviewStatus.AUTO_APPROVED, requests.latest(OWNER.roomNo()).getReviewStatus());
        assertEquals(2, sql.queryForObject("SELECT COUNT(*) FROM room_info WHERE status = 'DISSOLVED'", Integer.class));
        verify(cleanup).beginClose(OWNER.roomNo());
        verify(cleanup).beginClose("0123457");
    }

    /** 同一申请的相反审核结论只能提交一个，成员状态必须与胜出的决定一致。 */
    @Test
    void competingApprovalAndRejectionHaveOneResult() throws Exception {
        apply();
        long id = requests.pendingId(OWNER.roomNo());
        assertEquals(1, race(() -> review(id, APPROVED), () -> review(id, REJECTED)));
        if (requests.latest(OWNER.roomNo()).getReviewStatus() == APPROVED) {
            assertClosed("ADMIN");
        } else {
            assertEquals(REJECTED, requests.latest(OWNER.roomNo()).getReviewStatus());
            assertOpen();
        }
    }

    /** 直接解散不能遗留待审申请，原页面审核返回状态冲突。 */
    @Test
    void directDissolveFinishesPendingRequest() {
        apply();
        long id = requests.pendingId(OWNER.roomNo());
        tx.executeWithoutResult(status -> rooms.dissolveByRoomNo(OWNER.roomNo(), 63L));
        assertEquals(ErrorCode.CONFLICT, assertThrows(BizException.class, () -> review(id, APPROVED)).errorCode());
        var row = service.page(new RoomDissolveQuery()).items().getFirst();
        assertEquals(RoomDissolveReviewStatus.ADMIN_DISSOLVED, row.getReviewStatus());
        assertEquals(63L, row.getReviewerId());
        assertEquals(row.getReviewStatus().getSystemRemark(), row.getReviewRemark());
        assertClosed("ADMIN");
    }

    /** 按房主隔离建房记录，解散后保留历史，运营代建后优先返回有效房间。 */
    @Test
    void ownershipKeepsHistoryAndPrefersActiveRoom() {
        assertNull(info.getByOwner("87654321"));
        apply();
        assertEquals(OWNER.roomNo(), info.getByOwner(OWNER.userId()).getRoomNo());
        review(requests.pendingId(OWNER.roomNo()), APPROVED);
        var dissolved = rooms.mine(OWNER.userId());
        assertTrue(dissolved.hasCreated());
        assertNull(dissolved.room());

        // 即使存在主键更大的历史记录，也不能遮住有效的代建房间。
        sql.update("INSERT INTO room_info(id,room_no,owner_user_id,room_name,status) "
                + "VALUES (2,'0123457',?,'New','ACTIVE'),(3,'0123458',?,'Old','DISSOLVED')", OWNER.userId(), OWNER.userId());
        assertEquals("0123457", info.getByOwner(OWNER.userId()).getRoomNo());
    }

    /** Track 回退时保留待审房间，解散后只可查到运营重新创建的房间。 */
    @Test
    void trackResolvesOnlyActiveRoomDuringDissolutionAndRecreation() {
        apply();
        assertEquals(OWNER.roomNo(), info.getActiveRoomNoByOwner(OWNER.userId()));
        assertNull(info.getActiveRoomNoByOwner("87654321"));

        review(requests.pendingId(OWNER.roomNo()), APPROVED);
        assertNull(info.getActiveRoomNoByOwner(OWNER.userId()));
        sql.update("INSERT INTO room_info(id,room_no,owner_user_id,room_name,status) "
                + "VALUES (2,'0123457',?,'New','ACTIVE')", OWNER.userId());
        assertEquals("0123457", info.getActiveRoomNoByOwner(OWNER.userId()));
    }

    /** 注销结束待审申请、解除其他房间身份，仅清除本人的房间关注。 */
    @Test
    void cancelOwnerAndRemoveOtherRoomGrants() {
        apply();
        sql.update("INSERT INTO room_info(id,room_no,owner_user_id,room_name,status) "
                + "VALUES (2,'0123457','87654321','Other','ACTIVE')");
        sql.update("INSERT INTO room_admin VALUES ('0123457','01234567')");
        sql.update("INSERT INTO room_follow VALUES ('0123457','01234567'),('0123456','87654321')");
        tx.executeWithoutResult(txStatus -> cancellation.onCancelled(new AccountCancelledEvent(OWNER.userId())));
        var request = service.page(new RoomDissolveQuery()).items().getFirst();
        assertEquals(RoomDissolveReviewStatus.OWNER_CANCELLED, request.getReviewStatus());
        assertNull(request.getReviewerId());
        assertEquals(request.getReviewStatus().getSystemRemark(), request.getReviewRemark());
        assertThrows(BizException.class, request.getReviewStatus()::manualOperation);
        assertNull(info.getActiveRoomNoByOwner(OWNER.userId()));
        assertEquals("0123457", info.getActiveRoomNoByOwner("87654321"));
        assertEquals(0, sql.queryForObject("SELECT COUNT(*) FROM room_admin", Integer.class));
        assertEquals("87654321", sql.queryForObject("SELECT user_id FROM room_follow", String.class));
        assertEquals(2, sql.queryForObject("SELECT COUNT(*) FROM room_operation_log WHERE operator_type='SYSTEM'", Integer.class));
        verify(roles).invalidateAdmins("0123457");
        verify(publisher).roleChanged("0123457", OWNER.userId(), RoomRole.MEMBER);
        verify(cleanup).beginClose(OWNER.roomNo());
    }

    /** 回滚不关闭房间，重试时没有申请也可以解散且不产生假审核。 */
    @Test
    void cancelledOwnerWithoutRequestOnlyClosesAfterCommit() {
        var event = new AccountCancelledEvent(OWNER.userId());
        tx.executeWithoutResult(status -> {
            cancellation.onCancelled(event);
            status.setRollbackOnly();
        });
        assertOpen();
        tx.executeWithoutResult(status -> cancellation.onCancelled(event));
        assertClosed("SYSTEM");
        assertEquals(0, service.page(new RoomDissolveQuery()).total());
    }

    /** 运营直接解散无需房主申请，不伪造申请记录。 */
    @Test
    void directDissolveWithoutRequest() {
        tx.executeWithoutResult(status -> rooms.dissolveByRoomNo(OWNER.roomNo(), 63L));
        assertEquals(0, service.page(new RoomDissolveQuery()).total());
        assertClosed("ADMIN");
    }

    /** 当前房主提交。 */
    private void apply() {
        tx.executeWithoutResult(status -> service.apply(OWNER));
    }

    /** 运营审核指定编号的申请。 */
    private void review(long id, RoomDissolveReviewStatus decision) {
        tx.executeWithoutResult(status -> service.review(new RoomDissolveReviewCommand(id, decision, 42L, "处理意见")));
    }

    /** 申请和拒绝均保留管理员、黑名单和在线成员。 */
    private void assertOpen() {
        assertEquals("ACTIVE", sql.queryForObject("SELECT status FROM room_info", String.class));
        assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM room_admin", Integer.class));
        assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM room_blacklist", Integer.class));
        verify(cleanup, never()).beginClose(OWNER.roomNo());
    }

    /** 每个房间只产生一条解散日志并且只关闭一次。 */
    private void assertClosed(String operator) {
        assertEquals("DISSOLVED", sql.queryForObject("SELECT status FROM room_info", String.class));
        assertEquals(1, sql.queryForObject("SELECT close_pending FROM room_info", Integer.class));
        assertEquals(0, sql.queryForObject("SELECT COUNT(*) FROM room_admin", Integer.class));
        assertEquals(0, sql.queryForObject("SELECT COUNT(*) FROM room_blacklist", Integer.class));
        assertEquals(operator, sql.queryForObject(
                "SELECT operator_type FROM room_operation_log WHERE operation_type='DISSOLVE'", String.class));
        verify(cleanup).beginClose(OWNER.roomNo());
    }

    /** 两个独立线程同时发起请求，统计未被拒绝的次数。 */
    private static int race(Runnable left, Runnable right) throws Exception {
        var start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> runConcurrent(start, left));
            var b = executor.submit(() -> runConcurrent(start, right));
            return a.get(10, TimeUnit.SECONDS) + b.get(10, TimeUnit.SECONDS);
        }
    }

    /** 竞争失败只接受状态冲突，其他异常直接让测试失败。 */
    private static int runConcurrent(CyclicBarrier start, Runnable action) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            action.run();
            return 1;
        } catch (BizException ex) {
            assertEquals(ErrorCode.CONFLICT, ex.errorCode());
            return 0;
        }
    }
}
