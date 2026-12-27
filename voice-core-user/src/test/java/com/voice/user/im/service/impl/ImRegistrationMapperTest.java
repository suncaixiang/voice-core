package com.voice.user.im.service.impl;

import com.voice.user.im.dao.UserImAccountMapper;
import com.voice.user.im.enums.ImRegisterStatus;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证游客补偿终止状态、重扫范围及并发条件更新。
 *
 * @author scx
 */
class ImRegistrationMapperTest {
    /** 先仅创建 IM 表验证补偿扫描，再验证游客跳过和转正恢复。 */
    @Test
    void skipIsTerminalAndCannotOverwriteRegistration() {
        try (var pool = new HikariDataSource()) {
            pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
            var sql = new JdbcTemplate(pool);
            sql.execute("CREATE TABLE user_im_account(id BIGINT PRIMARY KEY, user_id CHAR(8), register_status VARCHAR(16))");
            sql.update("INSERT INTO user_im_account VALUES (1,'10000001','PENDING'),(2,'10000002','FAILED'),(3,'10000003','REGISTERED')");
            var config = new Configuration(new Environment("test", new SpringManagedTransactionFactory(), pool));
            config.setMapUnderscoreToCamelCase(true);
            config.addMapper(UserImAccountMapper.class);
            var mapper = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config)).getMapper(UserImAccountMapper.class);
            assertEquals(2, mapper.listUnregisteredAfter(0, 100).size());
            // 扫描无需账号表，实际写入时才检查该用户是否抢先完成转正。
            sql.execute("CREATE TABLE user_account(user_id CHAR(8) PRIMARY KEY, account_type VARCHAR(16))");
            sql.update("INSERT INTO user_account VALUES ('10000001','GUEST'),('10000002','GUEST'),('10000003','REGULAR')");
            assertEquals(1, mapper.markGuestSkipped(1));
            assertEquals(1, mapper.markGuestSkipped(2));
            assertEquals(0, mapper.markGuestSkipped(3));
            assertEquals(0, mapper.markGuestSkipped(1));
            assertEquals(0, mapper.markFailed(1));
            assertEquals(ImRegisterStatus.SKIPPED_GUEST.name(), mapper.getByUserId("10000001").getRegisterStatus());
            assertEquals(ImRegisterStatus.REGISTERED.name(), mapper.getByUserId("10000003").getRegisterStatus());
            assertTrue(mapper.listUnregisteredAfter(0, 100).isEmpty());
            // 只有转正的本人恢复补偿，不影响其他游客和已经注册的账号。
            sql.update("UPDATE user_account SET account_type='REGULAR' WHERE user_id='10000001'");
            assertEquals(1, mapper.resumeGuestRegistration("10000001"));
            assertEquals(0, mapper.markGuestSkipped(1));
            assertEquals(0, mapper.resumeGuestRegistration("10000001"));
            assertEquals(0, mapper.resumeGuestRegistration("10000003"));
            assertEquals("10000001", mapper.listUnregisteredAfter(0, 100).getFirst().getUserId());
            assertEquals(ImRegisterStatus.SKIPPED_GUEST.name(), mapper.getByUserId("10000002").getRegisterStatus());
        }
    }
}
