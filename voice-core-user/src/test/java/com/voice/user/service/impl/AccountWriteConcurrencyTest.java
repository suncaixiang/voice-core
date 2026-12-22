package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.config.dataobject.UserSettingDO;
import com.voice.config.service.SensitiveWordService;
import com.voice.config.service.UserSettingService;
import com.voice.infrastructure.config.RedisConfig;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.enums.ProfileOutcome;
import com.voice.user.model.command.CompleteProfileCommand;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 使用真实 Mapper 与独立事务验证资料列隔离及多实例最后一个注册名额。
 *
 * @author scx
 */
class AccountWriteConcurrencyTest {
    /** 每个用例独立数据库。 */
    private final HikariDataSource pool = new HikariDataSource();
    /** 测试数据准备与最终状态断言。 */
    private JdbcTemplate sql;
    /** 使用 Spring 事务管理的 Mapper。 */
    private UserAccountMapper accounts;

    /** 只建立本用例涉及的列，不能依赖真实用户库。 */
    @BeforeEach
    void prepare() {
        pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        sql = new JdbcTemplate(pool);
        sql.execute("""
                CREATE TABLE user_account(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id VARCHAR(8) UNIQUE,
                  account_type VARCHAR(16) DEFAULT 'REGULAR', status VARCHAR(16) DEFAULT 'INCOMPLETE',
                  login_method VARCHAR(16), nickname VARCHAR(40), introduction VARCHAR(120), gender VARCHAR(20), birth_date VARCHAR(16),
                  country_code VARCHAR(8), avatar_key VARCHAR(90), background_key VARCHAR(90),
                  register_device_id VARCHAR(50), register_ip VARCHAR(50), profile_completed_at TIMESTAMP,
                  cancelled_at TIMESTAMP, last_online_at TIMESTAMP, modified TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                  ON UPDATE CURRENT_TIMESTAMP)
                """);
        var config = new Configuration(new Environment("test", new SpringManagedTransactionFactory(), pool));
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(UserAccountMapper.class);
        accounts = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config)).getMapper(UserAccountMapper.class);
    }

    /** 关闭数据库连接池。 */
    @AfterEach
    void close() {
        pool.close();
    }

    /** 登录快照早于上线和注销，资料不能复原状态或清除独立字段。 */
    @Test
    void staleEditCannotRestoreCancelledAccount() {
        sql.update("INSERT INTO user_account(user_id,status,introduction) VALUES ('10000001','NORMAL','old')");
        var stale = accounts.getByUserId("10000001");
        var time = LocalDateTime.of(2026, 1, 1, 1, 0);
        var edit = new CompleteProfileCommand("Alice", null, null, null, "FEMALE", "2000-01-01", null);
        accounts.updateLastOnlineAt(stale.getUserId(), time);
        assertEquals(1, accounts.updateProfile(stale.getUserId(), edit));
        assertEquals("old", accounts.getByUserId(stale.getUserId()).getIntroduction());
        accounts.updateProfile(stale.getUserId(),
                new CompleteProfileCommand("Nora", "", null, null, "FEMALE", "2000-01-01", null));
        assertEquals(1, accounts.cancel(stale.getUserId(), time));
        assertEquals(0, accounts.updateProfile(stale.getUserId(), edit));
        var saved = accounts.getByUserId(stale.getUserId());
        assertEquals("CANCELLED", saved.getStatus());
        assertEquals("Nora", saved.getNickname());
        assertEquals(time, saved.getLastOnlineAt());
        org.junit.jupiter.api.Assertions.assertNull(saved.getIntroduction());
    }

    /** 两个 Redisson 客户端竞争同一设备或同一 IP，首个事务未提交前第二个不能进入。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = ".+")
    void sharedDimensionsRemainLockedThroughCommit() throws Exception {
        RedisProperties properties = new RedisProperties();
        properties.setHost("127.0.0.1");
        properties.setPort(Integer.parseInt(System.getProperty("voice.test.redis.port")));
        var first = new RedisConfig().redissonClient(properties);
        var second = new RedisConfig().redissonClient(properties);
        try {
            String prefix = "quota-it:" + UUID.randomUUID();
            var a = quota(first, prefix);
            var b = quota(second, prefix);
            compete(a, b, "device", "ip2", ProfileOutcome.DEVICE_LIMIT);
            compete(a, b, "other", "ip", ProfileOutcome.IP_LIMIT);
            compete(a, b, "device", "ip", ProfileOutcome.DEVICE_LIMIT);
            // 失败必须回滚并释放两把锁，其他账号仍可占用最后的名额。
            sql.update("UPDATE user_account SET status='INCOMPLETE' WHERE user_id='10000001'");
            assertThrows(IllegalStateException.class, () -> a.complete("10000001", row -> {
                throw new IllegalStateException("rollback");
            }));
            assertEquals(ProfileOutcome.DONE, b.complete("10000002", row -> row.getId()));
            assertThrows(BizException.class, () -> b.complete("10000002", row -> row.getId()));
        } finally {
            second.shutdown();
            first.shutdown();
        }
    }

    /** 不使用时间猜测事务先后，用栅栏让第一笔停在保存资料阶段。 */
    private void compete(RegistrationQuota first, RegistrationQuota second, String device, String ip,
                         ProfileOutcome expected) throws Exception {
        sql.update("DELETE FROM user_account WHERE user_id IN ('10000001','10000002')");
        sql.update("INSERT INTO user_account(user_id,register_device_id,register_ip) VALUES ('10000001','device','ip')");
        sql.update("INSERT INTO user_account(user_id,register_device_id,register_ip) VALUES ('10000002',?,?)", device, ip);
        var inside = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var workers = Executors.newSingleThreadExecutor()) {
            var result = workers.submit(() -> first.complete("10000001", row -> {
                inside.countDown();
                try {
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException ex) {
                    throw new IllegalStateException(ex);
                }
            }));
            try {
                assertTrue(inside.await(3, TimeUnit.SECONDS));
                assertEquals(ErrorCode.BUSY, assertThrows(BizException.class,
                        () -> second.complete("10000002", row -> row.getId())).errorCode());
            } finally {
                release.countDown();
            }
            assertEquals(ProfileOutcome.DONE, result.get(3, TimeUnit.SECONDS));
            assertEquals(expected, second.complete("10000002", row -> sql.update(
                    "UPDATE user_account SET nickname='saved' WHERE id=?", row.getId())));
            assertEquals("saved", accounts.getByUserId("10000002").getNickname());
            assertEquals("INCOMPLETE", accounts.getByUserId("10000002").getStatus());
        }
    }

    /** 模拟同一环境两个实例共用的配置和事务库。 */
    private RegistrationQuota quota(RedissonClient client, String prefix) {
        var settings = mock(UserSettingService.class);
        var config = new UserSettingDO();
        config.setDeviceRegisterLimit(1);
        config.setIpRegisterLimit(1);
        when(settings.get()).thenReturn(config);
        var quota = new RegistrationQuota();
        ReflectionTestUtils.setField(quota, "prefix", prefix);
        ReflectionTestUtils.setField(quota, "redis", client);
        ReflectionTestUtils.setField(quota, "accounts", accounts);
        ReflectionTestUtils.setField(quota, "userSettings", settings);
        ReflectionTestUtils.setField(quota, "userTransactionManager", new JdbcTransactionManager(pool));
        return quota;
    }

    /** 认证及列表投影只读取展示和权限字段，不读取设备信息。 */
    @Test
    void projectsOnlyRequiredColumns() {
        sql.update("INSERT INTO user_account(user_id,status,nickname,register_ip) VALUES ('10000005','NORMAL','one','test')");
        assertEquals("one", accounts.loginAccount("10000005").getNickname());
        assertEquals("NORMAL", accounts.loginStatus("10000005"));
        var ids = java.util.List.of("10000005");
        var author = accounts.listMomentProfiles(ids).getFirst();
        assertEquals("one", author.getNickname());
        assertEquals("REGULAR", author.getAccountType());
        assertEquals("REGULAR", accounts.listOnlineProfiles(ids).getFirst().getAccountType());
        assertEquals("REGULAR", accounts.lockRelationAccount("10000005").getAccountType());
        org.junit.jupiter.api.Assertions.assertNull(author.getRegisterIp());
        assertEquals("REGULAR", accounts.listMemberProfiles(ids).getFirst().getAccountType());
        org.junit.jupiter.api.Assertions.assertNull(accounts.loginStatus("10000006"));
    }

    /** 登录后到保存前被封禁，旧资料请求不得写入昵称或覆盖封禁状态。 */
    @Test
    void banWinsOverStaleEdit() {
        String user = "10000007";
        sql.update("INSERT INTO user_account(user_id,status,nickname) VALUES (?, 'NORMAL', 'Alice')", user);
        var before = accounts.getByUserId(user);
        var words = mock(SensitiveWordService.class);
        when(words.mask("Nora")).thenReturn("Nora");
        var profiles = new AccountProfileWriter(accounts, null, words, null, null, new JdbcTransactionManager(pool));
        var edit = new CompleteProfileCommand("Nora", null, null, null, "FEMALE", "2000-01-01", null);
        sql.update("UPDATE user_account SET status = 'BANNED' WHERE user_id = ?", user);
        assertEquals(ErrorCode.BANNED,
                assertThrows(BizException.class, () -> profiles.updateProfile(before.getUserId(), edit)).errorCode());
        var saved = accounts.getByUserId(user);
        assertEquals("BANNED", saved.getStatus());
        assertEquals("Alice", saved.getNickname());
    }
}
