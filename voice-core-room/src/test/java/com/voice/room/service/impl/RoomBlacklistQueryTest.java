package com.voice.room.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.voice.room.dao.RoomFollowMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.zaxxer.hikari.HikariDataSource;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 真实查询验证房间分页只判断房主方向，房外关注人列表则双向隐藏。
 *
 * @author scx
 */
class RoomBlacklistQueryTest {
    /** 第一间被房主拉黑，第二间在房间黑名单内，第三间只有查看者拉黑房主。 */
    @Test
    void filtersBeforePaginationInAllDiscoveryQueries() {
        try (var pool = new HikariDataSource()) {
            pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
            var sql = new JdbcTemplate(pool);
            init(sql);
            var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
            config.setMapUnderscoreToCamelCase(true);
            config.addMapper(RoomInfoMapper.class);
            config.addMapper(RoomFollowMapper.class);
            var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
            var rooms = session.getMapper(RoomInfoMapper.class);
            var follows = session.getMapper(RoomFollowMapper.class);
            String viewer = "10000001";
            assertEquals("0000003", rooms.listBeforeId(viewer, null, null, 1).getFirst().getRoomNo());
            var online = rooms.listActiveByRoomNos(viewer, List.of("0000001", "0000002", "0000003"));
            assertEquals(1, online.size());
            assertEquals("0000003", online.getFirst().getRoomNo());
            assertEquals("0000003", follows.listFollowing(viewer, null, null, 1).getFirst().getRoomNo());
            var page = follows.listFollowers(viewer, "0000003", null, null, 1);
            assertEquals("10000003", page.getFirst().getUserId());
            // 仅房间黑名单不会改变两人关系，解除本房限制无需重新关注。
            sql.update("DELETE FROM room_blacklist WHERE room_no='0000002'");
            assertEquals("0000002", follows.listFollowing(viewer, null, null, 1).getFirst().getRoomNo());
        }
    }

    /** 给每个查询准备相同的双向关系和房间关注顺序。 */
    private static void init(JdbcTemplate sql) {
        sql.execute("CREATE TABLE room_info(id BIGINT,room_no CHAR(7),owner_user_id CHAR(8),status VARCHAR(16))");
        sql.execute("CREATE TABLE room_follow(id BIGINT,user_id CHAR(8),room_no CHAR(7),created TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        sql.execute("CREATE TABLE user_account(user_id CHAR(8),nickname VARCHAR(30),avatar_key VARCHAR(40),status VARCHAR(16))");
        sql.execute("CREATE TABLE user_blacklist(user_id CHAR(8),target_user_id CHAR(8))");
        sql.execute("CREATE TABLE room_blacklist(room_no CHAR(7),user_id CHAR(8))");
        sql.update("INSERT INTO room_info VALUES (3,'0000001','10000002','ACTIVE'),(2,'0000002','10000003','ACTIVE'),"
                + "(1,'0000003','10000004','ACTIVE')");
        sql.update("INSERT INTO user_account VALUES ('10000002','B',NULL,'NORMAL'),('10000003','C',NULL,'NORMAL'),"
                + "('10000004','D',NULL,'NORMAL')");
        sql.update("INSERT INTO user_blacklist VALUES ('10000002','10000001'),('10000001','10000004')");
        sql.update("INSERT INTO room_blacklist VALUES ('0000002','10000001')");
        sql.update("INSERT INTO room_follow(id,user_id,room_no) VALUES (3,'10000001','0000001'),(2,'10000001','0000002'),"
                + "(1,'10000001','0000003'),(4,'10000003','0000003'),(5,'10000004','0000003'),(6,'10000002','0000003')");
    }
}
