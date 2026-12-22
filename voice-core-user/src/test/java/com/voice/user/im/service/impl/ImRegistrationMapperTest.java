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
    /** 独立测试库只创建 IM 表，验证扫描不需要查询或关联业务账号。 */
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
            assertEquals(1, mapper.markGuestSkipped(1));
            assertEquals(1, mapper.markGuestSkipped(2));
            assertEquals(0, mapper.markGuestSkipped(3));
            assertEquals(0, mapper.markGuestSkipped(1));
            assertEquals(0, mapper.markFailed(1));
            assertEquals(ImRegisterStatus.SKIPPED_GUEST.name(), mapper.getByUserId("10000001").getRegisterStatus());
            assertEquals(ImRegisterStatus.REGISTERED.name(), mapper.getByUserId("10000003").getRegisterStatus());
            assertTrue(mapper.listUnregisteredAfter(0, 100).isEmpty());
        }
    }
}
