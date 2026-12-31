package com.voice.user.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserFollowMapper;
import com.voice.user.dao.UserFriendMapper;
import com.voice.common.text.CursorCodec;
import com.voice.user.enums.UserRelationStatus;
import com.voice.user.enums.RedDotType;
import com.voice.user.model.RedDotSnapshot;
import com.voice.user.model.RelationListQuery;
import com.voice.user.model.RelationListResult;
import com.voice.user.model.RelationMember;
import com.voice.user.service.RedDotService;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.util.ReflectionTestUtils.setField;

/**
 * 用实际名单 SQL 验证关键词筛选、关系方向和过滤后的游标分页。
 *
 * @author scx
 */
class RelationListSearchTest {
    /** 名单所属的登录账号。 */
    private static final String VIEWER = "10000001";
    /** 每个用例使用独立的关系数据。 */
    private final HikariDataSource pool = new HikariDataSource();
    /** 使用真实的关系查询和名单组装。 */
    private final UserRelationServiceImpl service = new UserRelationServiceImpl();
    /** 三个入口共用的查询条件。 */
    private final RelationListQuery query = new RelationListQuery();

    /** 构造互关、单向关注、已注销和无关用户，所有关注时间相同以验证游标的次序。 */
    @BeforeEach
    void setup() {
        pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        var sql = new JdbcTemplate(pool);
        sql.execute("CREATE TABLE user_account (user_id CHAR(8) PRIMARY KEY, nickname VARCHAR(64), status VARCHAR(16), avatar_key VARCHAR)");
        sql.execute("CREATE TABLE user_follow (id BIGINT AUTO_INCREMENT PRIMARY KEY, follower_id CHAR(8),"
                + " following_id CHAR(8), relation_status VARCHAR(16) DEFAULT 'ACTIVE', created TIMESTAMP DEFAULT '2026-01-01 12:00:00')");
        sql.update("""
                INSERT INTO user_account (user_id, nickname, status) VALUES
                  ('10000001','本人','NORMAL'), ('80123456','Nora','NORMAL'),
                  ('20000002','小雨1234%_星','NORMAL'), ('30000003','清风','NORMAL'),
                  ('40000004','关注1234','NORMAL'), ('50000005','粉丝1234','NORMAL'),
                  ('60000006','注销1234','CANCELLED'), ('70000007','路人1234','NORMAL')
                """);
        // 最新的互关记录是已注销账号和不匹配账号，分页后再过滤会导致首页错误地返回空列表。
        sql.update("""
                INSERT INTO user_follow (follower_id, following_id) VALUES
                  ('10000001','80123456'), ('80123456','10000001'),
                  ('10000001','20000002'), ('20000002','10000001'),
                  ('10000001','40000004'), ('50000005','10000001'),
                  ('10000001','30000003'), ('30000003','10000001'),
                  ('10000001','60000006'), ('60000006','10000001'),
                  ('40000004','70000007'), ('70000007','40000004')
                """);
        sql.update("UPDATE user_account SET avatar_key='avatar/star' WHERE user_id='20000002'");
        FriendTestDatabase.migrate(pool);
        var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(UserAccountMapper.class);
        config.addMapper(UserFollowMapper.class);
        config.addMapper(UserFriendMapper.class);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var follows = session.getMapper(UserFollowMapper.class);
        var lists = new RelationListSupport();
        setField(lists, "accounts", session.getMapper(UserAccountMapper.class));
        setField(lists, "follows", follows);
        setField(service, "lists", lists);
        setField(service, "follows", follows);
        setField(service, "friends", session.getMapper(UserFriendMapper.class));
        var redDots = mock(RedDotService.class);
        when(redDots.get(VIEWER, RedDotType.FRIEND)).thenReturn(RedDotSnapshot.of(RedDotType.FRIEND, 8, 6));
        setField(service, "redDots", redDots);
        query.setUserId(VIEWER);
    }

    /** 释放测试连接。 */
    @AfterEach
    void close() {
        pool.close();
    }

    /** 纯数字同时命中用户号和昵称，不能绕过当前用户或关系方向。 */
    @Test
    void searchesOnlyPeersInEachList() {
        query.setKeyword("  1234  ");
        assertEquals(List.of("40000004", "20000002", "80123456"), ids(service.listFollowing(query)));
        assertEquals(List.of("50000005", "20000002", "80123456"), ids(service.listFollower(query)));
        assertEquals(List.of("20000002", "80123456"), ids(service.listFriend(query)));
    }

    /** 未传和空白都返回原名单，文字和特殊符号只按字面值匹配。 */
    @Test
    void searchesLiteralTextAndKeepsUnfilteredLists() {
        var all = List.of("30000003", "20000002", "80123456");
        assertEquals(all, ids(service.listFriend(query)));
        query.setKeyword("  ");
        assertEquals(all, ids(service.listFriend(query)));
        query.setKeyword("%_");
        assertEquals(List.of("20000002"), ids(service.listFollowing(query)));
        query.setKeyword("雨12");
        assertEquals(List.of("20000002"), ids(service.listFollower(query)));
        query.setKeyword("路人");
        assertEquals(List.of(), ids(service.listFriend(query)));
    }

    /** 筛选后再按时间和主键翻页，红点仍属于完整名单。 */
    @Test
    void filtersBeforePaginationAndPreservesRedDot() {
        query.setKeyword("1234");
        query.setSize(1);
        var first = service.listFriend(query);
        assertEquals(List.of("20000002"), ids(first));
        assertEquals(2, first.getRedDot().unreadCount());
        assertNotNull(first.getPage().nextCursor());
        query.setCursor(first.getPage().nextCursor());
        var last = service.listFriend(query);
        assertEquals(List.of("80123456"), ids(last));
        assertNull(last.getPage().nextCursor());
    }

    /** 旧游标跨版本继续翻页，名单查询不再依赖二次查询账号及双向关注。 */
    @Test
    void acceptsLegacyCursorAndReturnsFriendProfile() {
        var time = LocalDateTime.of(2026, 1, 1, 12, 0);
        query.setCursor(CursorCodec.encode(time, 8));
        query.setSize(1);
        setField(service, "lists", null);
        var result = service.listFriend(query);
        assertEquals(List.of("20000002"), ids(result));
        var item = result.getPage().items().getFirst();
        assertEquals("小雨1234%_星", item.getNickname());
        assertEquals("avatar/star", item.getAvatarKey());
        assertEquals(UserRelationStatus.FRIEND, item.getRelationStatus());
        assertEquals(time, item.getRelationCreatedAt());
        assertEquals(CursorCodec.encode(time, 4), result.getPage().nextCursor());
    }

    /** 按返回顺序核对实际可见的用户号。 */
    private static List<String> ids(RelationListResult result) {
        return result.getPage().items().stream().map(RelationMember::getUserId).toList();
    }
}
