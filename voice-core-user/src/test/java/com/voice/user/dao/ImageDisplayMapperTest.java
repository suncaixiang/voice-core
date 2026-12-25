package com.voice.user.dao;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.mapping.Environment;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 使用实际 Mapper SQL 校验每个场景的最新申请及人工复审列表。
 *
 * @author scx
 */
class ImageDisplayMapperTest {
    /** 清除后不能读回历史申请。机审拒绝和未完成的人工复审必须能同时表达。 */
    @Test
    void latestApplicationAndHumanQueueUseResourceDecision() {
        try (var pool = new HikariDataSource()) {
            pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
            var sql = new JdbcTemplate(pool);
            tables(sql);
            sql.update("INSERT INTO user_account VALUES ('10000001')");
            sql.update("INSERT INTO media_resource VALUES (1,'BACKGROUND','old','PASSED'),"
                    + "(2,'BACKGROUND','cleared','REJECTED'),(3,'AVATAR','new','REJECTED'),(4,'ROOM_COVER','room','REVIEWING')");
            sql.update("INSERT INTO media_change_request VALUES "
                    + "(1,'10000001','BACKGROUND',1,1,'old','PASSED'),(2,'10000001','BACKGROUND',2,2,'cleared','REJECTED'),"
                    + "(3,'10000001','AVATAR',3,3,'new','REVIEWING'),(4,'10000001','ROOM_COVER',4,4,'room','REVIEWING')");
            sql.update("INSERT INTO media_review_record VALUES (3,3,'AVATAR','new','REJECT','PENDING',CURRENT_TIMESTAMP),"
                    + "(4,4,'ROOM_COVER','room','UNAVAILABLE','PENDING',CURRENT_TIMESTAMP)");
            var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
            config.setMapUnderscoreToCamelCase(true);
            config.addMapper(MediaChangeRequestMapper.class);
            config.addMapper(MediaReviewRecordMapper.class);
            var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
            var changes = session.getMapper(MediaChangeRequestMapper.class);
            assertEquals(2, changes.currentImages("10000001").size());
            changes.clearFinished(changes.latestId("10000001", "BACKGROUND"));
            var remaining = changes.currentImages("10000001");
            assertEquals(1, remaining.size());
            assertEquals("new", remaining.getFirst().getObjectKey());
            assertEquals("REJECTED", remaining.getFirst().getResourceStatus());
            var reviews = session.getMapper(MediaReviewRecordMapper.class).listPending(new Page<>(1, 20)).getRecords();
            assertEquals(2, reviews.size());
            assertEquals("PENDING", reviews.getFirst().getEffectiveStatus());
            assertEquals("UNAVAILABLE", reviews.getFirst().getMachineStatus());
            assertEquals("REJECTED", reviews.getLast().getEffectiveStatus());
            assertEquals("PENDING", reviews.getLast().getHumanStatus());
            changes.cancelCover(4L);
            assertEquals("CANCELLED", changes.lockCover(4L, 4L).getStatus());
            assertEquals(1, session.getMapper(MediaReviewRecordMapper.class).listPending(new Page<>(1, 20)).getRecords().size());
        }
    }

    /** 只建立展示及审核列表实际关联的列。 */
    private static void tables(JdbcTemplate sql) {
        sql.execute("CREATE TABLE user_account(user_id CHAR(8))");
        sql.execute("CREATE TABLE media_resource(id BIGINT PRIMARY KEY, scene VARCHAR, object_key VARCHAR, status VARCHAR)");
        sql.execute("CREATE TABLE media_change_request(id BIGINT PRIMARY KEY, user_id CHAR(8), scene VARCHAR, resource_id BIGINT,"
                + " review_id BIGINT, object_key VARCHAR, status VARCHAR)");
        sql.execute("CREATE TABLE media_review_record(id BIGINT PRIMARY KEY, resource_id BIGINT, scene VARCHAR, object_key VARCHAR,"
                + " machine_status VARCHAR, human_status VARCHAR, created TIMESTAMP)");
        sql.execute("CREATE TABLE user_moment(id BIGINT, user_id CHAR(8))");
        sql.execute("CREATE TABLE user_moment_image(moment_id BIGINT, resource_id BIGINT)");
    }
}
