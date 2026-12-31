package com.voice.user.service.impl;

import com.voice.user.dao.UserBlacklistMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.enums.AccountType;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserFollowMapper;
import com.voice.user.dao.UserFollowRecordMapper;
import com.voice.user.dao.UserFriendMapper;
import com.voice.user.dao.UserIdentityMapper;
import com.voice.user.dao.UserRedDotMapper;
import com.voice.user.dao.UserStatisticsMapper;
import com.voice.user.im.dao.UserImAccountMapper;
import com.voice.user.model.AccountCancelledEvent;
import com.zaxxer.hikari.HikariDataSource;
import java.util.List;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 用真实关系和账号 Mapper 验证注销时的批量统计、并发和事务回滚。
 *
 * @author scx
 */
class AccountCancellationServiceTest {
    /** 每个测试独立数据库。 */
    private final HikariDataSource pool = new HikariDataSource();
    /** 读取事务最终结果。 */
    private final JdbcTemplate sql = new JdbcTemplate(pool);
    /** 模拟房间模块的同步事件入口。 */
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    /** 使用生产事务模板。 */
    private AccountCancellationService service;

    /** 本人分别有单向关注、粉丝和互关，另外保留一对不涉及本人的好友。 */
    @BeforeEach
    void setup() {
        pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        sql.execute("CREATE TABLE user_account(user_id CHAR(8) PRIMARY KEY, account_type VARCHAR(20), "
                + "status VARCHAR(20), cancelled_at TIMESTAMP)");
        sql.execute("CREATE TABLE user_identity(user_id CHAR(8))");
        sql.execute("CREATE TABLE user_im_account(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id CHAR(8) UNIQUE, "
                + "im_user_id VARCHAR(32), register_status VARCHAR(16))");
        sql.execute("CREATE TABLE user_blacklist(user_id CHAR(8),target_user_id CHAR(8))");
        sql.execute("CREATE TABLE user_follow(id BIGINT AUTO_INCREMENT PRIMARY KEY, created TIMESTAMP DEFAULT CURRENT_TIMESTAMP,"
                + " relation_status VARCHAR(16) DEFAULT 'ACTIVE', follower_id CHAR(8), following_id CHAR(8), UNIQUE(follower_id,following_id))");
        sql.execute("CREATE TABLE user_follow_record(follower_id CHAR(8), following_id CHAR(8), record_type VARCHAR(16), created TIMESTAMP)");
        sql.execute("CREATE TABLE user_red_dot(user_id CHAR(8))");
        sql.execute("CREATE TABLE user_statistics(user_id CHAR(8) PRIMARY KEY, following_count INT, "
                + "follower_count BIGINT, friend_count INT, modified TIMESTAMP)");
        for (String id : List.of("10000001", "10000002", "10000003", "10000004")) {
            sql.update("INSERT INTO user_account VALUES (?, 'REGULAR', 'NORMAL', NULL)", id);
            sql.update("INSERT INTO user_identity VALUES (?)", id);
            sql.update("INSERT INTO user_red_dot VALUES (?)", id);
        }
        sql.update("INSERT INTO user_blacklist VALUES ('10000001','10000004'),('10000004','10000001')");
        sql.update("INSERT INTO user_im_account(user_id,register_status) VALUES ('10000001','REGISTERED')");
        sql.update("INSERT INTO user_statistics VALUES ('10000001', 99, 99, 99, NULL), ('10000002', 9, 9, 9, NULL)");
        sql.update("""
                INSERT INTO user_follow(follower_id,following_id) VALUES ('10000001','10000002'),('10000003','10000001'),
                  ('10000001','10000004'),('10000004','10000001'),('10000002','10000003'),('10000003','10000002')
                """);
        sql.update("UPDATE user_follow SET relation_status='BLOCKED' WHERE follower_id='10000004' OR following_id='10000004'");
        FriendTestDatabase.migrate(pool);
        var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
        config.setMapUnderscoreToCamelCase(true);
        for (var type : List.of(UserBlacklistMapper.class, UserAccountMapper.class, UserFollowMapper.class, UserIdentityMapper.class,
                UserRedDotMapper.class, UserFollowRecordMapper.class, UserStatisticsMapper.class, UserImAccountMapper.class,
                UserFriendMapper.class)) {
            config.addMapper(type);
        }
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var follows = session.getMapper(UserFollowMapper.class);
        var friends = session.getMapper(UserFriendMapper.class);
        var relations = new UserRelationCleanupService(follows, friends, session.getMapper(UserFollowRecordMapper.class),
                session.getMapper(UserRedDotMapper.class), new RelationStatsSupport(session.getMapper(UserStatisticsMapper.class), follows, friends),
                session.getMapper(UserBlacklistMapper.class));
        service = new AccountCancellationService(session.getMapper(UserAccountMapper.class),
                session.getMapper(UserIdentityMapper.class), session.getMapper(UserImAccountMapper.class),
                relations, events, new JdbcTransactionManager(pool));
    }

    /** 关闭独立数据库。 */
    @AfterEach
    void close() {
        pool.close();
    }

    /** 两个入口同时注销仅记一次流水，真实双向关系和零值都能正确恢复。 */
    @Test
    void concurrentCancellationRebuildsOnlyAffectedUsers() throws Exception {
        // 同一账号已绑满三个平台，注销必须释放全部身份，其他三个账号不受影响。
        sql.update("INSERT INTO user_identity VALUES ('10000001'),('10000001')");
        var start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var tasks = java.util.stream.IntStream.range(0, 2).mapToObj(index -> executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                service.cancel("10000001", AccountType.REGULAR);
                return null;
            })).toList();
            for (var task : tasks) {
                task.get(10, TimeUnit.SECONDS);
            }
        }
        verify(events).publishEvent(new AccountCancelledEvent("10000001"));
        assertEquals(1, count("SELECT COUNT(*) FROM user_account WHERE status='CANCELLED' AND cancelled_at IS NOT NULL"));
        assertEquals(1, count("SELECT COUNT(*) FROM user_im_account WHERE register_status='DELETE_PENDING'"));
        assertEquals(3, count("SELECT COUNT(*) FROM user_identity"));
        assertEquals(0, count("SELECT COUNT(*) FROM user_identity WHERE user_id='10000001'"));
        assertEquals(3, count("SELECT COUNT(*) FROM user_red_dot"));
        assertEquals(2, count("SELECT COUNT(*) FROM user_follow"));
        assertEquals(0, count("SELECT COUNT(*) FROM user_blacklist"));
        assertEquals(4, count("SELECT COUNT(*) FROM user_follow_record WHERE record_type='UNFOLLOW'"));
        assertEquals(List.of("0/0/0", "1/1/1", "1/1/1", "0/0/0"), sql.queryForList(
                "SELECT CONCAT(following_count,'/',follower_count,'/',friend_count) FROM user_statistics ORDER BY user_id", String.class));
    }

    /** 冻结关系不回填，注销有效好友则双方名单和数量都归零。 */
    @Test
    void removesBothFriendDirectionsOnlyForCancelledAccount() {
        assertEquals(2, count("SELECT COUNT(*) FROM user_friend"));
        sql.update("INSERT INTO user_follow(follower_id,following_id) VALUES ('10000002','10000001')");
        FriendTestDatabase.migrate(pool);
        assertEquals(4, count("SELECT COUNT(*) FROM user_friend"));
        service.cancel("10000001", AccountType.REGULAR);
        assertEquals(0, count("SELECT COUNT(*) FROM user_friend WHERE user_id='10000001' OR friend_user_id='10000001'"));
        assertEquals(2, count("SELECT COUNT(*) FROM user_friend"));
        assertEquals(1, count("SELECT friend_count FROM user_statistics WHERE user_id='10000002'"));
        assertEquals(0, count("SELECT friend_count FROM user_statistics WHERE user_id='10000001'"));
    }

    /** 关注者跨越多个统计批次，最后一批也要保留与其他账号之间的单向关系。 */
    @Test
    void rebuildsCountsAcrossBatches() {
        for (int i = 1; i <= 201; i++) {
            String id = Integer.toString(20000000 + i);
            sql.update("INSERT INTO user_account VALUES (?, 'REGULAR', 'NORMAL', NULL)", id);
            sql.update("INSERT INTO user_follow(follower_id,following_id) VALUES (?, '10000001')", id);
        }
        sql.update("INSERT INTO user_follow(follower_id,following_id) VALUES ('20000201','10000002')");
        service.cancel("10000001", AccountType.REGULAR);
        assertEquals(205, count("SELECT COUNT(*) FROM user_statistics"));
        assertEquals(205, count("SELECT COUNT(*) FROM user_follow_record WHERE record_type='UNFOLLOW'"));
        assertEquals(202, count("SELECT COUNT(*) FROM user_statistics WHERE following_count=0 AND follower_count=0 AND friend_count=0"));
        assertEquals(List.of("1/2/1", "1/0/0"), sql.queryForList("""
                SELECT CONCAT(following_count,'/',follower_count,'/',friend_count) FROM user_statistics
                WHERE user_id IN ('10000002','20000201') ORDER BY user_id
                """, String.class));
    }

    /** 房间处理异常必须回滚注销、删除待办、关系及红点。 */
    @Test
    void roomFailureRollsBackEverything() {
        sql.update("INSERT INTO user_follow(follower_id,following_id) VALUES ('10000002','10000001')");
        FriendTestDatabase.migrate(pool);
        doThrow(new IllegalStateException()).when(events).publishEvent(new AccountCancelledEvent("10000001"));
        assertThrows(IllegalStateException.class, () -> service.cancel("10000001", AccountType.REGULAR));
        assertEquals(4, count("SELECT COUNT(*) FROM user_account WHERE status='NORMAL'"));
        assertEquals(1, count("SELECT COUNT(*) FROM user_im_account WHERE register_status='REGISTERED'"));
        assertEquals(4, count("SELECT COUNT(*) FROM user_identity"));
        assertEquals(4, count("SELECT COUNT(*) FROM user_red_dot"));
        assertEquals(7, count("SELECT COUNT(*) FROM user_follow"));
        assertEquals(4, count("SELECT COUNT(*) FROM user_friend"));
        assertEquals(0, count("SELECT COUNT(*) FROM user_follow_record"));
        assertEquals(99, count("SELECT friend_count FROM user_statistics WHERE user_id='10000001'"));
    }

    /** 游客发起注销后账号先完成了转正，锁内仍要保护正式账号及其绑定。 */
    @Test
    void staleGuestCannotCancelUpgradedAccount() {
        var error = assertThrows(BizException.class, () -> service.cancel("10000001", AccountType.GUEST));
        assertEquals(ErrorCode.CONFLICT, error.errorCode());
        assertEquals(1, count("SELECT COUNT(*) FROM user_account WHERE user_id='10000001' AND status='NORMAL'"));
        assertEquals(1, count("SELECT COUNT(*) FROM user_identity WHERE user_id='10000001'"));
    }

    /** 游客无关系也可注销，且不创建 IM 待办。 */
    @Test
    void guestWithoutRelationsDoesNotScheduleImRemoval() {
        sql.update("INSERT INTO user_account VALUES ('10000005', 'GUEST', 'NORMAL', NULL)");
        service.cancel("10000005", AccountType.GUEST);
        assertEquals(0, count("SELECT COUNT(*) FROM user_im_account WHERE user_id='10000005'"));
        assertEquals(0, count("SELECT friend_count FROM user_statistics WHERE user_id='10000005'"));
        assertEquals(6, count("SELECT COUNT(*) FROM user_follow"));
    }

    /** 读取单个计数。 */
    private int count(String statement) {
        return sql.queryForObject(statement, Integer.class);
    }
}
