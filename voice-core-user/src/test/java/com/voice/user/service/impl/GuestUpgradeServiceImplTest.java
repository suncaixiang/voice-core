package com.voice.user.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserIdentityMapper;
import com.voice.user.dao.UserLoginRecordMapper;
import com.voice.user.dto.ClientStamp;
import com.voice.user.dto.PlatformIdentityDTO;
import com.voice.user.enums.LoginMethod;
import com.voice.user.im.service.ImAccountService;
import com.voice.user.manager.IdentityTokenManager;
import com.voice.user.manager.LoginSessions;
import com.voice.user.manager.SessionManager;
import com.voice.user.model.command.GuestUpgradeCommand;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.util.ReflectionTestUtils.setField;

/**
 * 用真实账号行锁、绑定唯一索引和事务验证原地转正与失败回滚。
 *
 * @author scx
 */
class GuestUpgradeServiceImplTest {
    /** 原游客用户号。 */
    private static final String USER = "10000001";
    /** 本次转正请求上报的客户端信息。 */
    private static final ClientStamp CLIENT = new ClientStamp("device", "1", "IOS", "en", "iPhone 15", "18.2");
    /** 同一用户库的独立测试连接。 */
    private final HikariDataSource pool = new HikariDataSource();
    /** 准备数据及核对事务提交结果。 */
    private final JdbcTemplate sql = new JdbcTemplate(pool);
    /** 模拟平台授权。 */
    private final IdentityTokenManager tokens = mock(IdentityTokenManager.class);
    /** 观察原会话是否被换发或撤销。 */
    private final LoginSessions logins = mock(LoginSessions.class);
    /** 模拟注册设备互斥。 */
    private final SessionManager locks = mock(SessionManager.class);
    /** 模拟名额检查。 */
    private final RegistrationQuota quota = mock(RegistrationQuota.class);
    /** 确认转正时登记 IM 任务。 */
    private final ImAccountService im = mock(ImAccountService.class);
    /** 执行真实转正事务。 */
    private final GuestUpgradeServiceImpl service = new GuestUpgradeServiceImpl();

    /** 注册设备和本次请求设备刻意不同，验证选锁与正式注册信息的来源。 */
    @BeforeEach
    void setup() {
        pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        sql.execute("CREATE TABLE user_account(id BIGINT PRIMARY KEY, user_id CHAR(8) UNIQUE, account_type VARCHAR,"
                + " status VARCHAR, login_method VARCHAR, country_code VARCHAR, avatar_key VARCHAR, background_key VARCHAR,"
                + " register_device_id VARCHAR, register_ip VARCHAR, registered_at TIMESTAMP, nickname VARCHAR, last_login_at TIMESTAMP)");
        sql.execute("CREATE TABLE user_identity(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id CHAR(8) NOT NULL,"
                + " provider VARCHAR NOT NULL, provider_subject VARCHAR NOT NULL, email VARCHAR,"
                + " UNIQUE(user_id,provider), UNIQUE(provider,provider_subject))");
        sql.update("INSERT INTO user_account(id,user_id,account_type,status,login_method,register_device_id,nickname,last_login_at)"
                + " VALUES(1,?,'GUEST','NORMAL','GUEST','original','Visitor','2026-01-01 12:00:00')", USER);
        var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(UserAccountMapper.class);
        new ResourceDatabasePopulator(new ClassPathResource("sql/user-login-record.sql")).execute(pool);
        config.addMapper(UserIdentityMapper.class);
        config.addMapper(UserLoginRecordMapper.class);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var identities = session.getMapper(UserIdentityMapper.class);
        var bindings = new AccountIdentitySupport();
        setField(bindings, "identities", identities);
        setField(service, "accounts", session.getMapper(UserAccountMapper.class));
        setField(service, "identities", identities);
        setField(service, "loginRecords", session.getMapper(UserLoginRecordMapper.class));
        setField(service, "bindings", bindings);
        setField(service, "tokens", tokens);
        setField(service, "quota", quota);
        setField(service, "imAccounts", im);
        setField(service, "loginSessions", logins);
        setField(service, "sessions", locks);
        setField(service, "userTransactionManager", new JdbcTransactionManager(pool));
        when(tokens.verify(any(), eq("proof"))).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return new PlatformIdentityDTO("external", "Name", null, "member@example.org");
        });
        when(locks.withGuestLock(anyString(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        when(logins.matchesCurrent(anyString(), eq("active"))).thenReturn(true);
    }

    /** 释放各用例独立的连接池。 */
    @AfterEach
    void close() {
        pool.close();
    }

    /** 使用真实业务凭证验证转正不会换发 Access Token、Refresh Token 或创建第二个登录会话。 */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void originalTokensStillWorkAfterUpgrade() {
        var connection = new org.springframework.boot.autoconfigure.data.redis.RedisProperties();
        connection.setHost("127.0.0.1");
        connection.setPort(Integer.parseInt(System.getProperty("voice.test.redis.port")));
        var redis = new com.voice.infrastructure.config.RedisConfig().redissonClient(connection);
        try {
            var config = new com.voice.infrastructure.config.VoiceProperties();
            config.getAuth().setJwtSecret("test-token-cipher");
            var sessions = new LoginSessions();
            setField(sessions, "redis", redis);
            setField(sessions, "properties", config);
            setField(sessions, "prefixOverride", "auth:upgrade:" + UUID.randomUUID() + ":");
            sessions.init();
            var devices = new SessionManager();
            setField(devices, "redis", redis);
            setField(service, "loginSessions", sessions);
            setField(service, "sessions", devices);
            var issued = sessions.issue(USER, CLIENT);
            var request = new GuestUpgradeCommand(USER, issued.sessionId(), LoginMethod.APPLE, "proof", CLIENT, "127.0.0.1");
            service.upgrade(request, (id, login) -> assertEquals(issued.sessionId(), login));
            var current = sessions.authenticateSession(issued.accessToken(), false);
            assertEquals(USER, current.userId());
            assertEquals(issued.sessionId(), current.sessionId());
            // 能以原刷新凭证正常轮换，且轮换发生在同一次登录上。
            assertEquals(issued.sessionId(), sessions.refresh(issued.refreshToken()).sessionId());
            assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM user_login_record", Integer.class));
            assertEquals("REGULAR", sql.queryForObject("SELECT account_type FROM user_account WHERE user_id=?",
                    String.class, current.userId()));
        } finally {
            redis.shutdown();
        }
    }

    /** 三种授权都绑定原用户，退房发生在修改之前，成功后不更新最近登录时间。 */
    @ParameterizedTest
    @EnumSource(value = LoginMethod.class, names = {"GOOGLE", "APPLE", "FACEBOOK"})
    void keepsOriginalSessionAndAccount(LoginMethod method) {
        var request = command(USER, method);
        assertFalse(request.toString().contains("proof"));
        var left = new java.util.ArrayList<String>();
        service.upgrade(request, (user, session) -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertGuest();
            left.add(user + "/" + session);
        });
        assertEquals(List.of(USER + "/active"), left);
        verify(locks).withGuestLock(eq("original"), any());
        assertEquals(method.name(), sql.queryForObject("""
                SELECT login_method FROM user_login_record WHERE user_id=? AND device_id='device'
                  AND platform='IOS' AND app_version='1' AND client_language='en' AND login_ip='127.0.0.1'
                  AND device_model='iPhone 15' AND os_version='18.2'
                """, String.class, USER));
        verify(quota).requireAvailable("device", "127.0.0.1");
        verify(im).enqueue(USER);
        verify(logins, times(2)).matchesCurrent(USER, "active");
        verifyNoMoreInteractions(logins);
        assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM user_account WHERE id=1 AND user_id=?"
                + " AND account_type='REGULAR' AND status='INCOMPLETE' AND login_method=? AND nickname='Visitor'"
                + " AND register_device_id='device' AND register_ip='127.0.0.1' AND registered_at IS NOT NULL"
                + " AND last_login_at='2026-01-01 12:00:00'", Integer.class, USER, method.name()));
        assertEquals(USER, sql.queryForObject("SELECT user_id FROM user_identity WHERE provider=?"
                + " AND provider_subject='external' AND email='member@example.org'", String.class, method.name()));
        // 原登录发起的另一次授权不能再添加其他平台。
        rejectBeforeLeave(method == LoginMethod.APPLE ? LoginMethod.GOOGLE : LoginMethod.APPLE, ErrorCode.CONFLICT);
    }

    /** 平台被占用、非法平台、注册名额已满和失效会话都不应打断旁听。 */
    @Test
    void rejectsBeforeLeave() {
        rejectBeforeLeave(LoginMethod.GUEST, ErrorCode.BAD_REQUEST);
        verifyNoInteractions(tokens);
        sql.update("INSERT INTO user_identity(user_id,provider,provider_subject) VALUES('10000002','APPLE','external')");
        rejectBeforeLeave(LoginMethod.APPLE, ErrorCode.IDENTITY_IN_USE);
        sql.update("DELETE FROM user_identity WHERE user_id='10000002'");
        when(logins.matchesCurrent(USER, "active")).thenReturn(false);
        rejectBeforeLeave(LoginMethod.GOOGLE, ErrorCode.SESSION_REVOKED);
        doThrow(new BizException(ErrorCode.DEVICE_LIMIT)).when(quota).requireAvailable(any(), any());
        rejectBeforeLeave(LoginMethod.FACEBOOK, ErrorCode.DEVICE_LIMIT);
        assertGuest();
        verifyNoInteractions(im);
    }

    /** 封禁、注销发生在用户授权期间时，禁止使用游客登录覆盖变更。 */
    @Test
    void respectsAccountStatus() {
        sql.update("UPDATE user_account SET status='BANNED' WHERE user_id=?", USER);
        rejectBeforeLeave(LoginMethod.GOOGLE, ErrorCode.BANNED);
        sql.update("UPDATE user_account SET status='CANCELLED' WHERE user_id=?", USER);
        rejectBeforeLeave(LoginMethod.APPLE, ErrorCode.UNAUTHORIZED);
        verifyNoInteractions(im);
    }

    /** 退房失败不写入，退房后凭证失效则账号修改与绑定全部回滚。 */
    @Test
    void rollsBackWhenLeaveFailsOrSessionIsLost() {
        var request = command(USER, LoginMethod.GOOGLE);
        assertEquals(ErrorCode.ROOM_UNAVAILABLE, assertThrows(BizException.class, () ->
                service.upgrade(request, (user, session) -> { throw new BizException(ErrorCode.ROOM_UNAVAILABLE); })).errorCode());
        assertGuest();
        verifyNoInteractions(im);
        when(logins.matchesCurrent(USER, "active")).thenReturn(true, false);
        assertEquals(ErrorCode.SESSION_REVOKED, assertThrows(BizException.class, () ->
                service.upgrade(request, (user, session) -> assertEquals(USER, user))).errorCode());
        verify(im).enqueue(USER);
        assertGuest();
    }

    /** 不同游客均已通过归属预检时，最终只允许一个账号完成绑定。 */
    @Test
    void competingGuestsCannotSharePlatform() throws Exception {
        sql.update("INSERT INTO user_account(id,user_id,account_type,status,login_method,register_device_id)"
                + " VALUES(2,'10000002','GUEST','NORMAL','GUEST','another')");
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> compete(USER, barrier));
            var second = pool.submit(() -> compete("10000002", barrier));
            assertNotEquals(first.get(8, TimeUnit.SECONDS), second.get(8, TimeUnit.SECONDS));
        }
        assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM user_account WHERE account_type='GUEST'", Integer.class));
        assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM user_identity i JOIN user_account a ON i.user_id=a.user_id"
                + " WHERE a.account_type='REGULAR' AND a.status='INCOMPLETE'", Integer.class));
        assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM user_login_record", Integer.class));
        verify(im).enqueue(anyString());
    }

    /** 等待两个独立事务都到达退房步骤，构造预检后抢占唯一键的交错。 */
    private boolean compete(String user, CyclicBarrier barrier) {
        try {
            service.upgrade(command(user, LoginMethod.APPLE), (id, login) -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                } catch (Exception ex) {
                    throw new AssertionError(ex);
                }
            });
            return true;
        } catch (BizException ex) {
            assertEquals(ErrorCode.IDENTITY_IN_USE, ex.errorCode());
            return false;
        }
    }

    /** 所有前置拒绝都不能执行退房回调。 */
    private void rejectBeforeLeave(LoginMethod method, ErrorCode expected) {
        var error = assertThrows(BizException.class, () -> service.upgrade(command(USER, method),
                (user, login) -> fail("不应触发退房")));
        assertEquals(expected, error.errorCode());
    }

    /** 不允许出现已绑定但仍为游客的中间状态。 */
    private void assertGuest() {
        assertEquals(0, sql.queryForObject("SELECT COUNT(*) FROM user_login_record WHERE user_id=?", Integer.class, USER));
        assertEquals("GUEST", sql.queryForObject("SELECT account_type FROM user_account WHERE user_id=?", String.class, USER));
        assertEquals(0, sql.queryForObject("SELECT COUNT(*) FROM user_identity WHERE user_id=?", Integer.class, USER));
    }

    /** 固定本次请求的设备与认证会话。 */
    private static GuestUpgradeCommand command(String user, LoginMethod method) {
        return new GuestUpgradeCommand(user, "active", method, "proof", CLIENT, "127.0.0.1");
    }
}
