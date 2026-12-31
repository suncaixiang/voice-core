package com.voice.user.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserFollowMapper;
import com.voice.user.dao.UserFollowRecordMapper;
import com.voice.user.dao.UserFriendMapper;
import com.voice.user.dao.UserStatisticsMapper;
import com.voice.user.model.RedDotSnapshot;
import com.voice.user.model.RelationLimits;
import com.voice.user.service.BizOutboxPublisher;
import com.voice.user.service.RedDotService;
import com.voice.user.service.UserBlacklistService;
import com.voice.user.service.UserRelationLimitService;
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

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 使用生产 Mapper 和独立事务验证互关、取关、移除粉丝以及写入异常时的原子性。
 *
 * @author scx
 */
class FriendshipTransactionTest {
    /** 发起操作的正式用户号。 */
    private static final String FIRST = "10000001";
    /** 对端用户号。 */
    private static final String SECOND = "10000002";
    /** 每个用例独占内存数据库。 */
    private final HikariDataSource pool = new HikariDataSource();
    /** 在事务外核对提交结果。 */
    private final JdbcTemplate sql = new JdbcTemplate(pool);
    /** 在事务末尾模拟出站消息失败。 */
    private final BizOutboxPublisher outbox = mock(BizOutboxPublisher.class);
    /** 从真实业务入口执行关系变更。 */
    private final UserRelationServiceImpl service = new UserRelationServiceImpl();
    /** 同时测试双向记录和完整实体映射。 */
    private UserFriendMapper friends;

    /** 从无关注、无统计行的两个账号开始，事务内按真实数据计算初值。 */
    @BeforeEach
    void setup() {
        pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        sql.execute("CREATE TABLE user_account(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id CHAR(8) UNIQUE, "
                + "account_type VARCHAR(20), status VARCHAR(20))");
        sql.execute("CREATE TABLE user_follow(id BIGINT AUTO_INCREMENT PRIMARY KEY, follower_id CHAR(8), following_id CHAR(8), "
                + "relation_status VARCHAR(16) DEFAULT 'ACTIVE', created TIMESTAMP(0), UNIQUE(follower_id, following_id))");
        sql.execute("CREATE TABLE user_follow_record(id BIGINT AUTO_INCREMENT PRIMARY KEY, follower_id CHAR(8), "
                + "following_id CHAR(8), record_type VARCHAR(16), created TIMESTAMP)");
        sql.execute("CREATE TABLE user_statistics(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id CHAR(8) UNIQUE, "
                + "following_count INT, follower_count BIGINT, friend_count INT, modified TIMESTAMP)");
        sql.update("INSERT INTO user_account(user_id,account_type,status) VALUES (?, 'REGULAR','NORMAL'), "
                + "(?, 'REGULAR','NORMAL')", FIRST, SECOND);
        FriendTestDatabase.migrate(pool);
        var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
        config.setMapUnderscoreToCamelCase(true);
        for (var type : List.of(UserAccountMapper.class, UserFollowMapper.class, UserFollowRecordMapper.class,
                UserFriendMapper.class, UserStatisticsMapper.class)) {
            config.addMapper(type);
        }
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var follows = session.getMapper(UserFollowMapper.class);
        friends = session.getMapper(UserFriendMapper.class);
        var stats = new RelationStatsSupport(session.getMapper(UserStatisticsMapper.class), follows, friends);
        var limits = mock(UserRelationLimitService.class);
        when(limits.forFollow()).thenReturn(new RelationLimits(1000, 500));
        var dots = mock(RedDotService.class);
        when(dots.markUnread(any(), any())).thenAnswer(call -> RedDotSnapshot.of(call.getArgument(1), 1L, 0L));
        ReflectionTestUtils.setField(service, "accounts", session.getMapper(UserAccountMapper.class));
        ReflectionTestUtils.setField(service, "blacklist", mock(UserBlacklistService.class));
        ReflectionTestUtils.setField(service, "transactionManager", new JdbcTransactionManager(pool));
        ReflectionTestUtils.setField(service, "writer", new RelationWriter(follows, new FriendshipWriter(friends),
                session.getMapper(UserFollowRecordMapper.class), stats, limits, dots, outbox, new ObjectMapper()));
    }

    /** 释放测试连接。 */
    @AfterEach
    void close() {
        pool.close();
    }

    /** 两个相反方向各提交一次，重试不重复建好友。两种解除入口均保留另一方向。 */
    @Test
    void concurrentFollowsAndBothRemovalPaths() throws Exception {
        try (var threads = Executors.newFixedThreadPool(2)) {
            var a = threads.submit(() -> service.follow(FIRST, SECOND));
            var b = threads.submit(() -> service.follow(SECOND, FIRST));
            a.get(5, TimeUnit.SECONDS);
            b.get(5, TimeUnit.SECONDS);
        }
        service.follow(FIRST, SECOND);
        assertCounts(2, 2, 1);
        var row = friends.selectById(sql.queryForObject("SELECT id FROM user_friend WHERE user_id = ?", Long.class, FIRST));
        assertNotNull(row.getId());
        assertNotNull(row.getCreated());
        assertNotNull(row.getModified());
        assertEquals(SECOND, row.getFriendUserId());
        assertEquals(2L, row.getSortFollowId());
        assertEquals(sql.queryForObject("SELECT MAX(created) FROM user_follow", java.time.LocalDateTime.class), row.getFriendAt());

        service.unfollow(FIRST, SECOND);
        assertCounts(1, 3, 0);
        assertEquals(SECOND, sql.queryForObject("SELECT follower_id FROM user_follow", String.class));
        service.follow(FIRST, SECOND);
        assertCounts(2, 4, 1);
        assertEquals(3L, sql.queryForObject("SELECT MIN(sort_follow_id) FROM user_friend", Long.class));
        service.removeFollower(FIRST, SECOND);
        assertCounts(1, 5, 0);
        assertEquals(FIRST, sql.queryForObject("SELECT follower_id FROM user_follow", String.class));
    }

    /** 好友已写入后出站消息失败，第二条关注、两行好友及相关计数和流水一起回滚。 */
    @Test
    void rollbackOnOutboxFailure() {
        service.follow(FIRST, SECOND);
        doThrow(new IllegalStateException("outbox")).when(outbox).enqueueBatch(any(), any());
        assertThrows(IllegalStateException.class, () -> service.follow(SECOND, FIRST));
        assertCounts(1, 1, 0);
    }

    /** 模拟迁移漏行，拒绝提交会掩盖不一致的取关和计数变更。 */
    @Test
    void rollbackOnIncompletePair() {
        service.follow(FIRST, SECOND);
        service.follow(SECOND, FIRST);
        sql.update("DELETE FROM user_friend WHERE user_id = ?", FIRST);
        assertThrows(IllegalStateException.class, () -> service.unfollow(SECOND, FIRST));
        assertEquals(2, sql.queryForObject("SELECT COUNT(*) FROM user_follow", Integer.class));
        assertEquals(1, friends.countByUserId(SECOND));
        assertEquals(2, sql.queryForObject("SELECT SUM(friend_count) FROM user_statistics", Integer.class));
    }

    /** 双方的好友名单和统计快照必须同时反映本次关系变化。 */
    private void assertCounts(int edges, int records, int friendCount) {
        assertEquals(edges, sql.queryForObject("SELECT COUNT(*) FROM user_follow", Integer.class));
        assertEquals(records, sql.queryForObject("SELECT COUNT(*) FROM user_follow_record", Integer.class));
        for (var id : List.of(FIRST, SECOND)) {
            assertEquals(friendCount, friends.countByUserId(id));
            assertEquals(friendCount, sql.queryForObject("SELECT friend_count FROM user_statistics WHERE user_id = ?",
                    Integer.class, id));
        }
    }
}
