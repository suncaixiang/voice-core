package com.voice.user.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.voice.user.dao.UserMomentCommentMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.enums.MomentCommentDeleteRole;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.util.ReflectionTestUtils.setField;

/**
 * 用存量回填脚本和实际 Mapper 验证评论总数与级联删除一致。
 *
 * @author scx
 */
class MomentCommentCountTest {
    /** 重复回填后删除一级评论，已单删的回复不再扣数，同帖其他评论和批次外动态不受影响。 */
    @Test
    void rebuildsAndDeductsOnlyNewlyDeletedRows() {
        try (var pool = new HikariDataSource()) {
            pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
            var sql = new JdbcTemplate(pool);
            sql.execute("CREATE TABLE user_moment(id BIGINT PRIMARY KEY, comment_count INT, modified TIMESTAMP)");
            sql.execute("""
                    CREATE TABLE user_moment_comment(id BIGINT PRIMARY KEY, moment_id BIGINT, parent_id BIGINT,
                        status VARCHAR, deleted_at TIMESTAMP, delete_role VARCHAR, deleted_by_id VARCHAR)
                    """);
            sql.update("INSERT INTO user_moment(id, comment_count) VALUES (1,2), (2,1), (3,5)");
            sql.update("""
                    INSERT INTO user_moment_comment(id, moment_id, parent_id, status) VALUES
                      (11,1,NULL,'NORMAL'), (12,1,11,'NORMAL'), (13,1,11,'DELETED'), (14,1,11,'NORMAL'),
                      (15,1,NULL,'NORMAL'), (21,2,NULL,'DELETED')
                    """);
            // 真实脚本按动态编号重算，重复执行不得在旧值上叠加回复数。
            var file = Path.of("docs", "upgrade-moment-comment-count.sql");
            var range = "SET @start_id = 1; SET @end_id = 2;";
            var rebuild = new ResourceDatabasePopulator(new ByteArrayResource(range.getBytes(StandardCharsets.UTF_8)),
                    new FileSystemResource(Files.exists(file) ? file : Path.of("..").resolve(file)));
            rebuild.execute(pool);
            rebuild.execute(pool);
            String counts = "SELECT comment_count FROM user_moment ORDER BY id";
            assertEquals(List.of(4, 0, 5), sql.queryForList(counts, Integer.class));

            // 两次删除同一根评论，首次只扣根和两条正常回复，仍剩另一条一级评论。
            var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
            config.addMapper(UserMomentMapper.class);
            config.addMapper(UserMomentCommentMapper.class);
            var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
            var writer = new MomentCommentWriter();
            setField(writer, "moments", session.getMapper(UserMomentMapper.class));
            setField(writer, "commentMapper", session.getMapper(UserMomentCommentMapper.class));
            var root = new UserMomentCommentDO();
            root.setId(11L);
            root.setMomentId(1L);
            var tx = new TransactionTemplate(new DataSourceTransactionManager(pool));
            tx.executeWithoutResult(status -> writer.softDelete(root, "123", MomentCommentDeleteRole.ADMIN));
            tx.executeWithoutResult(status -> writer.softDelete(root, "456", MomentCommentDeleteRole.ADMIN));
            assertEquals(List.of(1, 0, 5), sql.queryForList(counts, Integer.class));
            assertEquals(List.of(15L), sql.queryForList(
                    "SELECT id FROM user_moment_comment WHERE moment_id=1 AND status='NORMAL'", Long.class));
        }
    }
}
