package com.voice.user.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.CursorCodec;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserMomentLikeMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.model.MomentLikeView;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.util.ReflectionTestUtils.setField;

/**
 * 用实际动态和点赞查询验证名单可见性、分页以及取消点赞后的结果。
 *
 * @author scx
 */
class MomentLikeListTest {
    /** 每个用例独享数据库，避免点赞变动影响其他用例。 */
    private final HikariDataSource pool = new HikariDataSource();
    /** 动态查询与取消点赞共用同一组 Mapper。 */
    private final MomentServiceImpl service = new MomentServiceImpl();

    /** 同秒点赞混入其他动态、已注销和不存在的用户，验证过滤发生在分页之前。 */
    @BeforeEach
    void setup() {
        pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        var sql = new JdbcTemplate(pool);
        sql.execute("CREATE TABLE user_account(user_id CHAR(8) PRIMARY KEY, nickname VARCHAR, avatar_key VARCHAR, status VARCHAR)");
        sql.execute("""
                CREATE TABLE user_moment(id BIGINT PRIMARY KEY, user_id CHAR(8), content VARCHAR, image_count INT,
                  like_count INT DEFAULT 0, comment_count INT, status VARCHAR, deleted_at TIMESTAMP,
                  deleted_by_type VARCHAR, deleted_by_id VARCHAR, created TIMESTAMP, modified TIMESTAMP)
                """);
        sql.execute("""
                CREATE TABLE user_moment_like(id BIGINT AUTO_INCREMENT PRIMARY KEY, moment_id BIGINT, user_id CHAR(8),
                  created TIMESTAMP DEFAULT '2026-12-31 10:00:00', UNIQUE(moment_id, user_id))
                """);
        sql.update("""
                INSERT INTO user_account VALUES ('10000001','作者',NULL,'NORMAL'), ('01234567','Nora','avatar/nora','NORMAL'),
                  ('10000003','已注销','private','CANCELLED'), ('10000004','Leo',NULL,'NORMAL')
                """);
        sql.update("""
                INSERT INTO user_moment(id,user_id,status,like_count) VALUES
                  (1,'10000001','COMPLETED',5), (2,'10000001','COMPLETED',1), (3,'10000001','PENDING',0),
                  (4,'10000001','FAILED',0), (5,'10000001','DELETED',0), (6,'10000003','COMPLETED',0),
                  (7,'10000007','COMPLETED',0)
                """);
        sql.update("""
                INSERT INTO user_moment_like(moment_id,user_id) VALUES (1,'10000001'),(1,'10000004'),(1,'01234567'),
                  (1,'10000003'),(1,'10000007'),(2,'10000004')
                """);
        var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(UserAccountMapper.class);
        config.addMapper(UserMomentMapper.class);
        config.addMapper(UserMomentLikeMapper.class);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var views = new MomentViewSupport();
        var likes = session.getMapper(UserMomentLikeMapper.class);
        var moments = session.getMapper(UserMomentMapper.class);
        setField(views, "likes", likes);
        setField(service, "views", views);
        setField(service, "moments", moments);
        setField(service, "accounts", session.getMapper(UserAccountMapper.class));
        setField(service, "likeWriter", new MomentLikeWriter(likes, moments));
    }

    /** 关闭当前用例的连接。 */
    @AfterEach
    void close() {
        pool.close();
    }

    /** 游标必须指向最后一位已返回的用户，即使该用户取消点赞，后续页也不能漏人。 */
    @Test
    void pagesVisibleUsersByLikeId() {
        var first = service.likes(1, null, 2);
        var time = LocalDateTime.of(2026, 12, 31, 10, 0);
        assertEquals(List.of(new MomentLikeView(3, "01234567", "Nora", "avatar/nora", time),
                new MomentLikeView(2, "10000004", "Leo", null, time)), first.items());
        assertEquals(CursorCodec.encode(time, 2), first.nextCursor());
        service.unlike(1, "10000004");
        var last = service.likes(1, first.nextCursor(), 2);
        assertEquals(List.of(new MomentLikeView(1, "10000001", "作者", null, time)), last.items());
        assertNull(last.nextCursor());
        assertEquals(List.of("01234567", "10000001"),
                service.likes(1, null, null).items().stream().map(MomentLikeView::userId).toList());
    }

    /** 取消唯一的赞后仍能正常查看空名单，错误游标不能回退到首页。 */
    @Test
    void emptyPageAndMalformedCursor() {
        service.unlike(2, "10000004");
        var page = service.likes(2, null, null);
        assertTrue(page.items().isEmpty());
        assertNull(page.nextCursor());
        assertEquals(ErrorCode.BAD_REQUEST, assertThrows(BizException.class, () -> service.likes(2, "!", 1)).errorCode());
    }

    /** 待审、失败、已删除、不存在及作者不可见的动态都不开放名单。 */
    @Test
    void hidesUnavailableMoments() {
        for (long id : List.of(3L, 4L, 5L, 6L, 7L, 8L)) {
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class, () -> service.likes(id, null, 1)).errorCode());
        }
    }
}
