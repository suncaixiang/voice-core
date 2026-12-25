package com.voice.user.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dao.BizOutboxMapper;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserReportMapper;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.ReportMessageType;
import com.voice.user.enums.ReportReasonType;
import com.voice.user.enums.ReportSource;
import com.voice.user.enums.ReportStatus;
import com.voice.user.manager.CommittedTasks;
import com.voice.user.model.AdminReportQuery;
import com.voice.user.model.command.HandleReportCommand;
import com.voice.user.model.command.SubmitReportCommand;
import com.voice.user.service.MediaResourceService;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 举报提交、筛选、回执和并发处理使用独立事务和真实 Mapper。
 *
 * @author scx
 */
class UserReportServiceImplTest {
    /** 真实的业务事务，数据库只存在于当前测试内。 */
    private final HikariDataSource pool = new HikariDataSource();
    /** 验证事务及数据库自动维护的字段。 */
    private JdbcTemplate sql;
    /** 独立线程使用独立连接。 */
    private TransactionTemplate tx;
    /** 被测服务。 */
    private final UserReportServiceImpl service = new UserReportServiceImpl();
    /** 模拟已上传的证据。 */
    private final MediaResourceService resources = mock(MediaResourceService.class);
    /** 断线补发及接收端确认。 */
    private final ReportReceiptServiceImpl receipts = new ReportReceiptServiceImpl();
    /** 提交人的业务号。 */
    private static final String REPORTER = "01234567";
    /** 被举报账号。 */
    private static final String TARGET = "88888888";

    /** 只创建本业务依赖的列，H2 用文本模拟 MySQL 的 JSON 字符串读写。 */
    @BeforeEach
    void setup() {
        pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        tx = new TransactionTemplate(new JdbcTransactionManager(pool));
        sql = new JdbcTemplate(pool);
        sql.execute("""
                CREATE TABLE user_report(id BIGINT AUTO_INCREMENT PRIMARY KEY, reporter_user_id CHAR(8) NOT NULL,
                  target_user_id CHAR(8), source VARCHAR(32), target_id VARCHAR(128), reason_type VARCHAR(32),
                  details TEXT, attachments TEXT, content_snapshot TEXT NOT NULL, status VARCHAR(16), handler_id BIGINT,
                  handled_at TIMESTAMP, handle_remark TEXT, created TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                  modified TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP)
                """);
        sql.execute("""
                CREATE TABLE biz_outbox(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id CHAR(8), message_type VARCHAR(32),
                  payload TEXT, status VARCHAR(16), created TIMESTAMP, claim_token VARCHAR(36), locked_until TIMESTAMP,
                  next_retry_time TIMESTAMP, last_error VARCHAR(255), published_at TIMESTAMP)
                """);
        var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
        config.setMapUnderscoreToCamelCase(true);
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.H2));
        config.addInterceptor(interceptor);
        config.addMapper(UserReportMapper.class);
        config.addMapper(BizOutboxMapper.class);
        var sessions = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        ReflectionTestUtils.setField(service, "reports", sessions.getMapper(UserReportMapper.class));
        ReflectionTestUtils.setField(service, "resources", resources);
        var json = new ObjectMapper();
        ReflectionTestUtils.setField(service, "json", json);
        prepareOutbox(sessions.getMapper(BizOutboxMapper.class), json);
        var snapshots = new ReportSnapshotService();
        var accounts = mock(UserAccountMapper.class);
        var user = new UserAccountDO();
        user.setUserId(TARGET);
        user.setNickname("公开昵称");
        user.setRegisterIp("private");
        when(accounts.getByUserId(TARGET)).thenReturn(user);
        ReflectionTestUtils.setField(snapshots, "accounts", accounts);
        var display = new ProfileImageDisplayServiceImpl();
        ReflectionTestUtils.setField(display, "settings", mock(com.voice.config.service.UserSettingService.class));
        ReflectionTestUtils.setField(snapshots, "profileImages", display);
        ReflectionTestUtils.setField(service, "snapshots", snapshots);
    }

    /** 阻止真实外发，保留同事务待办写入和重连取回逻辑。 */
    private void prepareOutbox(BizOutboxMapper mapper, ObjectMapper json) {
        var publisher = new BizOutboxPublisherImpl();
        ReflectionTestUtils.setField(publisher, "outbox", mapper);
        ReflectionTestUtils.setField(publisher, "tasks", mock(CommittedTasks.class));
        ReflectionTestUtils.setField(service, "outbox", publisher);
        var delivery = new BizOutboxDelivery();
        ReflectionTestUtils.setField(delivery, "json", json);
        ReflectionTestUtils.setField(receipts, "outbox", mapper);
        ReflectionTestUtils.setField(receipts, "delivery", delivery);
    }

    /** 关闭测试连接池。 */
    @AfterEach
    void close() {
        pool.close();
    }

    /** 生成登录用户提交的资料举报。 */
    private static SubmitReportCommand report() {
        var command = new SubmitReportCommand();
        command.setSource(ReportSource.USER_PROFILE);
        command.setTargetId(TARGET);
        command.setTargetUserId("00000000");
        command.setReporterUserId(REPORTER);
        command.setLanguage("zh-CN");
        command.setReasonType(ReportReasonType.SPAM);
        return command;
    }

    /** 消息与举报同进同退，客户端只能确认本人的举报事件。 */
    @Test
    void rollbackAndReceiptRecovery() {
        var command = report();
        tx.executeWithoutResult(status -> {
            service.submit(command);
            status.setRollbackOnly();
        });
        assertEquals(0L, service.page(new AdminReportQuery()).total());
        assertNull(receipts.next(REPORTER));
        tx.executeWithoutResult(status -> service.submit(command));
        assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM biz_outbox", Integer.class));
        String raw = sql.queryForObject("SELECT content_snapshot FROM user_report", String.class);
        assertTrue(raw.contains("公开昵称"));
        assertFalse(raw.contains("private"));
        var page = service.page(new AdminReportQuery());
        var item = page.items().getFirst();
        assertEquals(TARGET, item.getTargetUserId());
        assertEquals(ReportStatus.PENDING, item.getStatus());
        assertNull(item.getContentSnapshot());
        assertEquals("公开昵称", service.detail(item.getId()).getContentSnapshot().getNickname());
        Long event = sql.queryForObject("SELECT id FROM biz_outbox", Long.class);
        sql.update("UPDATE biz_outbox SET status='PROCESSING', claim_token='worker' WHERE id=?", event);
        assertNull(receipts.acknowledge(TARGET, event));
        String frame = receipts.next(REPORTER);
        assertTrue(frame.contains("report_received"));
        assertTrue(frame.contains("我们已收到您的举报"));
        assertTrue(frame.contains("\"eventId\":\"" + event + "\""));
        assertFalse(frame.contains(TARGET));
        assertNull(receipts.acknowledge(REPORTER, event));
        assertNull(receipts.next(REPORTER));
        assertEquals("ACKED", sql.queryForObject("SELECT status FROM biz_outbox", String.class));
    }

    /** 证据顺序独立于查库顺序，图片消息不记录客户端伪造的目标编号。 */
    @Test
    void privateImageAndMixedEvidence() {
        var command = report();
        command.setSource(ReportSource.PRIVATE_MESSAGE);
        command.setTargetUserId(TARGET);
        command.setMessageType(ReportMessageType.IMAGE);
        command.setLanguage("en");
        var image = file("a", "png", "image/png");
        var video = file("b", "mp4", "video/mp4");
        var original = file("c", "png", "image/png");
        var clip = file("d", "mov", "video/quicktime");
        var keys = List.of(video.getObjectKey(), image.getObjectKey(), clip.getObjectKey());
        command.setObjectKeys(keys);
        command.setMessageContent(original.getObjectKey());
        when(resources.list(ImageScene.REPORT, List.of(video.getObjectKey(), image.getObjectKey(),
                clip.getObjectKey(), original.getObjectKey()))).thenReturn(List.of(original, image, video, clip));
        when(resources.list(ImageScene.REPORT, keys)).thenReturn(List.of(clip, image, video));
        tx.executeWithoutResult(status -> service.submit(command));
        var item = service.detail(1L);
        assertNull(item.getTargetId());
        assertEquals(TARGET, item.getTargetUserId());
        assertEquals(original.getObjectKey(), item.getContentSnapshot().getContent());
        assertEquals(3, item.getAttachments().size());
        assertEquals("video/mp4", item.getAttachments().getFirst().contentType());
        assertEquals("video/quicktime", item.getAttachments().getLast().contentType());
        assertTrue(receipts.next(REPORTER).contains("within 24 hours."));
        command.setMessageContent(video.getObjectKey());
        assertThrows(BizException.class, () -> service.submit(command));
        assertEquals(1L, service.page(new AdminReportQuery()).total());
    }

    /** 组装免审核证据。 */
    private static MediaResourceDO file(String symbol, String suffix, String type) {
        var row = new MediaResourceDO();
        row.setObjectKey("report/20261222/" + symbol.repeat(32) + "." + suffix);
        row.setContentType(type);
        row.setStatus("PASSED");
        return row;
    }

    /** 自报、空说明、过长说明、无效和跨场景资源均不产生回执。 */
    @Test
    void rejectsInvalidEvidenceAndSelf() {
        var command = report();
        command.setReporterUserId(TARGET);
        assertThrows(BizException.class, () -> service.submit(command));
        command.setReporterUserId(REPORTER);
        command.setReasonType(ReportReasonType.OTHER);
        command.setDetails("   ");
        assertThrows(BizException.class, () -> service.submit(command));
        command.setDetails("字".repeat(501));
        assertThrows(BizException.class, () -> service.submit(command));
        command.setDetails("字".repeat(500));
        String key = file("a", "png", "image/png").getObjectKey();
        for (var keys : List.of(List.of(key), List.of(key, key), List.of("avatar/1.png"), List.of("a", "b", "c", "d"))) {
            command.setObjectKeys(keys);
            assertThrows(BizException.class, () -> service.submit(command));
        }
        assertNull(receipts.next(REPORTER));
        assertEquals(0L, service.page(new AdminReportQuery()).total());
    }

    /** 同时筛选、单项筛选和同秒提交时的分页次序。 */
    @Test
    void filtersOnlyReporterAndReason() {
        var command = report();
        tx.executeWithoutResult(status -> service.submit(command));
        command.setReasonType(ReportReasonType.FRAUD);
        tx.executeWithoutResult(status -> service.submit(command));
        command.setReporterUserId("55555555");
        tx.executeWithoutResult(status -> service.submit(command));
        var query = new AdminReportQuery();
        query.setReasonType(ReportReasonType.FRAUD);
        query.setSize(1);
        query.setPage(2);
        var result = service.page(query);
        assertEquals(2L, result.total());
        assertEquals(3L, result.items().getFirst().getId());
        query.setPage(1);
        query.setReporterUserId(REPORTER);
        assertEquals(1L, service.page(query).total());
        assertEquals(2L, service.page(query).items().getFirst().getId());
    }

    /** 备注可空，完成时记录操作人和处理时间，且不再发送回执。 */
    @Test
    void completesWithoutRemarkOrAnotherReceipt() {
        tx.executeWithoutResult(status -> service.submit(report()));
        tx.executeWithoutResult(status -> service.handle(new HandleReportCommand(1L, 22L, null)));
        var row = service.detail(1L);
        assertEquals(ReportStatus.COMPLETED, row.getStatus());
        assertEquals(22L, row.getHandlerId());
        assertNotNull(row.getHandledAt());
        assertNull(row.getHandleRemark());
        assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM biz_outbox", Integer.class));
        var missing = assertThrows(BizException.class, () -> service.handle(new HandleReportCommand(2L, 22L, null)));
        assertEquals(ErrorCode.CONFLICT, missing.errorCode());
    }

    /** 并发处理仅一次成功，原处理人重复提交也不能覆盖首次记录。 */
    @Test
    void concurrentCompletion() throws Exception {
        tx.executeWithoutResult(status -> service.submit(report()));
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> complete(41L, barrier));
            var b = workers.submit(() -> complete(42L, barrier));
            assertTrue(a.get(5, TimeUnit.SECONDS) ^ b.get(5, TimeUnit.SECONDS));
        }
        var row = service.detail(1);
        assertEquals(ReportStatus.COMPLETED, row.getStatus());
        assertEquals(row.getHandlerId().toString(), row.getHandleRemark());
        var duplicate = assertThrows(BizException.class, () -> service.handle(
                new HandleReportCommand(1L, row.getHandlerId(), "重复提交")));
        assertEquals(ErrorCode.CONFLICT, duplicate.errorCode());
        var updated = service.detail(1);
        assertEquals(row.getHandlerId(), updated.getHandlerId());
        assertEquals(row.getHandledAt(), updated.getHandledAt());
        assertEquals(row.getHandleRemark(), updated.getHandleRemark());
    }

    /** 以独立数据库事务发起一次状态变更。 */
    private boolean complete(long handler, CyclicBarrier barrier) throws Exception {
        barrier.await(3, TimeUnit.SECONDS);
        try {
            tx.executeWithoutResult(status -> service.handle(
                    new HandleReportCommand(1L, handler, Long.toString(handler))));
            return true;
        } catch (BizException ex) {
            assertEquals(ErrorCode.CONFLICT, ex.errorCode());
            return false;
        }
    }
}
