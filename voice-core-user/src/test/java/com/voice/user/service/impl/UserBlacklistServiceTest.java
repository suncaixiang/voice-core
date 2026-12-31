package com.voice.user.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserBlacklistMapper;
import com.voice.user.dao.UserFollowMapper;
import com.voice.user.dao.UserFriendMapper;
import com.voice.user.dao.UserMomentCommentMapper;
import com.voice.user.dao.UserMomentLikeMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dao.UserStatisticsMapper;
import com.voice.user.enums.UserRelationStatus;
import com.voice.user.model.UserBlacklistChangedEvent;
import com.zaxxer.hikari.HikariDataSource;
import java.util.List;
import java.util.UUID;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 使用生产 Mapper 和独立事务验证拉黑、恢复、列表、名额与并发。
 *
 * @author scx
 */
class UserBlacklistServiceTest {
    /** 操作者。 */
    private static final String FIRST = "10000001";
    /** 互关对象。 */
    private static final String SECOND = "10000002";
    /** 游客。 */
    private static final String GUEST = "10000003";
    /** 各用例独立数据库。 */
    private final HikariDataSource pool = new HikariDataSource();
    /** 校验事务实际提交结果。 */
    private final JdbcTemplate sql = new JdbcTemplate(pool);
    /** 同事务监听器入口。 */
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    /** 真实拉黑服务。 */
    private final UserBlacklistServiceImpl service = new UserBlacklistServiceImpl();
    /** 关注查询。 */
    private UserFollowMapper follows;
    /** 双向好友及原始游标。 */
    private UserFriendMapper friends;
    /** 验证好友动态与名单使用同一份关系。 */
    private UserMomentMapper moments;
    /** 拉黑与动态查询共用本次测试的业务库。 */
    private SqlSessionTemplate session;
    /** 模拟代理事务。 */
    private TransactionTemplate tx;

    /** 两个正式账号互关，游客没有任何关注关系。 */
    @BeforeEach
    void setup() {
        pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        sql.execute("CREATE TABLE user_account(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id CHAR(8) UNIQUE, "
                + "account_type VARCHAR(20), status VARCHAR(20), nickname VARCHAR(30), avatar_key VARCHAR(30))");
        sql.execute("CREATE TABLE user_follow(id BIGINT AUTO_INCREMENT PRIMARY KEY, follower_id CHAR(8), following_id CHAR(8), "
                + "relation_status VARCHAR(16) DEFAULT 'ACTIVE', created TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        sql.execute("CREATE TABLE user_statistics(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id CHAR(8) UNIQUE, "
                + "following_count INT,follower_count BIGINT,friend_count INT,modified TIMESTAMP)");
        sql.execute("CREATE TABLE user_blacklist(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id CHAR(8), target_user_id CHAR(8), "
                + "created TIMESTAMP DEFAULT CURRENT_TIMESTAMP, UNIQUE(user_id,target_user_id))");
        sql.update("INSERT INTO user_account(user_id,account_type,status,nickname) VALUES "
                + "(?,'REGULAR','NORMAL','Alice'),(?,'REGULAR','NORMAL','Bob'),(?,'GUEST','NORMAL','Guest')", FIRST, SECOND, GUEST);
        sql.update("INSERT INTO user_follow(follower_id,following_id) VALUES (?,?),(?,?)", FIRST, SECOND, SECOND, FIRST);
        sql.update("UPDATE user_follow SET created = '2026-01-02 10:00:00' WHERE follower_id=?", FIRST);
        sql.update("UPDATE user_follow SET created = '2026-01-01 10:00:00' WHERE follower_id=?", SECOND);
        sql.execute("CREATE TABLE user_moment(id BIGINT PRIMARY KEY, user_id CHAR(8), status VARCHAR, "
                + "like_count INT DEFAULT 0, comment_count INT DEFAULT 0)");
        sql.update("INSERT INTO user_moment(id,user_id,status) VALUES (1,?,'COMPLETED'),(2,?,'PENDING'),(3,?,'COMPLETED'),(4,?,'COMPLETED')",
                SECOND, SECOND, GUEST, SECOND);
        FriendTestDatabase.migrate(pool);
        var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
        config.setMapUnderscoreToCamelCase(true);
        for (var type : List.of(UserAccountMapper.class, UserFollowMapper.class, UserBlacklistMapper.class,
                UserFriendMapper.class, UserMomentMapper.class, UserMomentCommentMapper.class, UserMomentLikeMapper.class,
                UserStatisticsMapper.class)) {
            config.addMapper(type);
        }
        session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        follows = session.getMapper(UserFollowMapper.class);
        friends = session.getMapper(UserFriendMapper.class);
        moments = session.getMapper(UserMomentMapper.class);
        ReflectionTestUtils.setField(service, "accounts", session.getMapper(UserAccountMapper.class));
        ReflectionTestUtils.setField(service, "blocks", session.getMapper(UserBlacklistMapper.class));
        ReflectionTestUtils.setField(service, "follows", follows);
        ReflectionTestUtils.setField(service, "friendships", new FriendshipWriter(friends));
        ReflectionTestUtils.setField(service, "stats", new RelationStatsSupport(session.getMapper(UserStatisticsMapper.class), follows, friends));
        ReflectionTestUtils.setField(service, "events", events);
        tx = new TransactionTemplate(new JdbcTransactionManager(pool));
    }

    /** 释放测试连接。 */
    @AfterEach
    void close() {
        pool.close();
    }

    /** 拉黑双方在对方动态下的历史评论、回复和点赞继续展示，计数不随关系变化。 */
    @Test
    void keepsBothUsersPreviousCommentsAndLikes() {
        // 动态 1 属于被拉黑人，动态 5 属于操作人。双方都曾给对方点赞、留言并收到回复。
        sql.update("INSERT INTO user_moment(id,user_id,status,like_count,comment_count) VALUES (5,?,'COMPLETED',1,2)", FIRST);
        sql.update("UPDATE user_moment SET like_count=1, comment_count=2 WHERE id=1");
        sql.execute("CREATE TABLE user_moment_like(id BIGINT PRIMARY KEY, moment_id BIGINT, user_id CHAR(8), "
                + "created TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        sql.update("INSERT INTO user_moment_like(id,moment_id,user_id) VALUES (1,1,?),(2,5,?)", FIRST, SECOND);
        sql.execute("CREATE TABLE user_moment_comment(id BIGINT PRIMARY KEY, moment_id BIGINT, user_id CHAR(8), "
                + "content VARCHAR, parent_id BIGINT, reply_to_user_id CHAR(8), status VARCHAR, created TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        sql.update("""
                INSERT INTO user_moment_comment(id,moment_id,user_id,content,parent_id,reply_to_user_id,status) VALUES
                  (11,1,?,'留言',NULL,NULL,'NORMAL'), (12,1,?,'回复',11,?,'NORMAL'),
                  (51,5,?,'留言',NULL,NULL,'NORMAL'), (52,5,?,'回复',51,?,'NORMAL')
                """, FIRST, SECOND, FIRST, SECOND, FIRST, SECOND);
        tx.executeWithoutResult(t -> service.add(FIRST, SECOND));

        // 拉黑限制双方新增互动，公开动态的历史展示仍使用原作者和回复对象。
        var rows = new MomentRowSupport();
        ReflectionTestUtils.setField(rows, "accounts", session.getMapper(UserAccountMapper.class));
        var views = new MomentViewSupport();
        ReflectionTestUtils.setField(views, "rows", rows);
        ReflectionTestUtils.setField(views, "comments", session.getMapper(UserMomentCommentMapper.class));
        ReflectionTestUtils.setField(views, "likes", session.getMapper(UserMomentLikeMapper.class));
        assertHistory(views, 1L, SECOND, FIRST);
        assertHistory(views, 5L, FIRST, SECOND);
    }

    /** 分别从动态作者和互动人的视角核对名单、已赞状态及评论内容。 */
    private void assertHistory(MomentViewSupport views, long momentId, String author, String viewer) {
        assertTrue(service.restricted(viewer, author));
        var post = moments.listSquare(momentId + 1, 1).getFirst();
        assertEquals(momentId, post.getId());
        assertEquals(1, post.getLikeCount());
        assertEquals(2, post.getCommentCount());
        assertTrue(views.liked(viewer, momentId));
        assertEquals(viewer, views.pageLikes(momentId, null, 10).items().getFirst().userId());
        var comments = views.pageComments(momentId, null, 10).items();
        assertEquals(2, comments.size());
        assertEquals(author, comments.getFirst().getUserId());
        assertEquals("回复", comments.getFirst().getContent());
        assertEquals(viewer, comments.getFirst().getReplyToUserId());
        assertEquals(comments.getLast().getId(), comments.getFirst().getParentId());
        assertEquals(viewer, comments.getLast().getUserId());
        assertEquals("留言", comments.getLast().getContent());
    }

    /** 相反方向并发拉黑只扣一次，重复解除也不能提前恢复。 */
    @Test
    void mutualBlockAndRestore() throws Exception {
        var original = friends.listFriend(FIRST, "Bob", null, null, 2);
        assertEquals(2L, original.getFirst().sortFollowId());
        assertEquals(java.time.LocalDateTime.of(2026, 1, 2, 10, 0), original.getFirst().friendAt());
        assertEquals(4L, moments.listFriends(FIRST, null, 1).getFirst().getId());
        assertEquals(1L, moments.listFriends(FIRST, 4L, 1).getFirst().getId());
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> tx.executeWithoutResult(t -> service.add(FIRST, SECOND)));
            var b = pool.submit(() -> tx.executeWithoutResult(t -> service.add(SECOND, FIRST)));
            a.get(5, TimeUnit.SECONDS);
            b.get(5, TimeUnit.SECONDS);
        }
        tx.executeWithoutResult(t -> service.add(FIRST, SECOND));
        assertTrue(service.state(FIRST, SECOND).blockedByMe());
        assertEquals(UserRelationStatus.NONE, service.state(FIRST, SECOND).relation());
        assertTrue(friends.listFriend(FIRST, "Bob", null, null, 2).isEmpty());
        assertEquals(0, friends.countByUserId(SECOND));
        assertTrue(moments.listFriends(FIRST, null, 5).isEmpty());
        assertTrue(follows.listFollowing(FIRST, "0002", null, null, 2).isEmpty());
        assertTrue(follows.listFollower(FIRST, null, null, null, 2).isEmpty());
        assertEquals(0, count("friend_count", FIRST));
        assertEquals(0, count("following_count", SECOND));
        tx.executeWithoutResult(t -> service.remove(FIRST, SECOND));
        tx.executeWithoutResult(t -> service.remove(FIRST, SECOND));
        assertFalse(service.state(FIRST, SECOND).blockedByMe());
        assertTrue(service.restricted(FIRST, SECOND));
        assertEquals(0, friends.countByUserId(FIRST));
        assertEquals(0, friends.countByUserId(SECOND));
        assertEquals(ErrorCode.INTERACTION_RESTRICTED,
                assertThrows(BizException.class, () -> service.requireInteraction(FIRST, SECOND)).errorCode());
        sql.update("UPDATE user_statistics SET following_count=5000,friend_count=5000 WHERE user_id=?", FIRST);
        tx.executeWithoutResult(t -> service.remove(SECOND, FIRST));
        assertEquals(5001, count("following_count", FIRST));
        assertEquals(5001, count("friend_count", FIRST));
        assertEquals(1, count("follower_count", SECOND));
        assertEquals(UserRelationStatus.FRIEND, service.state(FIRST, SECOND).relation());
        assertEquals(original, friends.listFriend(FIRST, "Bob", null, null, 2));
        assertEquals(1, friends.countByUserId(SECOND));
        assertEquals(2, moments.listFriends(FIRST, null, 5).size());
        verify(events, times(4)).publishEvent(any(UserBlacklistChangedEvent.class));
    }

    /** 验证单向统计及原始方向，另一侧不能凭空多一条关注。 */
    @Test
    void keepsSingleDirection() {
        sql.update("DELETE FROM user_follow WHERE follower_id=?", SECOND);
        FriendTestDatabase.migrate(pool);
        tx.executeWithoutResult(t -> service.add(SECOND, FIRST));
        assertEquals(0, count("following_count", FIRST));
        assertEquals(0, count("follower_count", SECOND));
        tx.executeWithoutResult(t -> service.remove(SECOND, FIRST));
        assertEquals(UserRelationStatus.FOLLOWING, service.state(FIRST, SECOND).relation());
        assertEquals(0, count("friend_count", FIRST));
        assertEquals(0, friends.countByUserId(FIRST));
        assertEquals(0, friends.countByUserId(SECOND));
        assertEquals(1, count("following_count", FIRST));
        assertEquals(1, count("follower_count", SECOND));
    }

    /** 游客双向可拉黑，列表只返回自己发起的方向。 */
    @Test
    void guestListAndCursor() {
        tx.executeWithoutResult(t -> service.add(GUEST, FIRST));
        tx.executeWithoutResult(t -> service.add(SECOND, GUEST));
        assertEquals(1, service.list(GUEST, null, 20).items().size());
        assertEquals(2, service.restrictedUsers(GUEST, List.of(FIRST, SECOND)).size());
        tx.executeWithoutResult(t -> service.add(GUEST, SECOND));
        var first = service.list(GUEST, null, 1);
        assertEquals(SECOND, first.items().getFirst().userId());
        assertEquals(FIRST, service.list(GUEST, first.nextCursor(), 1).items().getFirst().userId());
        assertEquals(0, sql.queryForObject("SELECT COUNT(*) FROM user_statistics", Integer.class));
        assertThrows(BizException.class, () -> service.add(GUEST, GUEST));
    }

    /** 下游房间或 IM 任务写入失败时，名单和数量一起回滚。 */
    @Test
    void rollback() {
        doThrow(new IllegalStateException()).when(events).publishEvent(any(UserBlacklistChangedEvent.class));
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(t -> service.add(FIRST, SECOND)));
        assertFalse(service.restricted(FIRST, SECOND));
        assertEquals(UserRelationStatus.FRIEND, service.state(FIRST, SECOND).relation());
        assertEquals(1, friends.countByUserId(FIRST));
        assertEquals(1, friends.countByUserId(SECOND));
    }

    /** 读取固定统计列。 */
    private int count(String column, String user) {
        return sql.queryForObject("SELECT " + column + " FROM user_statistics WHERE user_id=?", Integer.class, user);
    }
}
