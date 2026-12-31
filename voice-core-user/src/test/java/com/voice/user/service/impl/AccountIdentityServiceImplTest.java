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
import com.voice.user.manager.CountryLookup;
import com.voice.user.manager.IdentityTokenManager;
import com.voice.user.manager.LoginSessions;
import com.voice.user.manager.PlatformAvatarImporter;
import com.voice.user.model.IdentityBinding;
import com.voice.user.model.command.LoginCommand;
import com.voice.user.service.UserPresenceService;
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

import static com.voice.user.enums.LoginMethod.APPLE;
import static com.voice.user.enums.LoginMethod.FACEBOOK;
import static com.voice.user.enums.LoginMethod.GOOGLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.util.ReflectionTestUtils.setField;

/**
 * 用真实 Mapper、唯一索引和独立事务验证身份归属、最后一个平台及登录时序。
 *
 * @author scx
 */
class AccountIdentityServiceImplTest {
    /** 使用 Google 注册的测试用户。 */
    private static final String FIRST = "10000001";
    /** 使用 Apple 注册的测试用户。 */
    private static final String SECOND = "10000002";
    /** 每个用例独立数据库。 */
    private final HikariDataSource pool = new HikariDataSource();
    /** 准备数据及核对持久化结果。 */
    private final JdbcTemplate sql = new JdbcTemplate(pool);
    /** 仅模拟外部身份平台，明确区分凭证和用户号。 */
    private final IdentityTokenManager tokens = mock(IdentityTokenManager.class);
    /** 捕获签发并模拟等待期间的登录失效。 */
    private final LoginSessions sessions = mock(LoginSessions.class);
    /** 控制头像转存与解绑交错的时间。 */
    private final PlatformAvatarImporter avatars = mock(PlatformAvatarImporter.class);
    /** 在唯一键竞争测试中控制实际插入的时机。 */
    private final AccountIdentitySupport support = spy(new AccountIdentitySupport());
    /** 管理已有 Voice 账号的登录方式。 */
    private AccountIdentityServiceImpl service;
    /** 与绑定写入使用相同数据源的正式登录入口。 */
    private final LoginServiceImpl login = new LoginServiceImpl();

    /** 两个已注册账号分别拥有一条原始绑定。 */
    @BeforeEach
    void setup() {
        pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        sql.execute("CREATE TABLE user_account(id BIGINT PRIMARY KEY, user_id CHAR(8) UNIQUE, account_type VARCHAR,"
                + " status VARCHAR, login_method VARCHAR, last_login_at TIMESTAMP)");
        sql.execute("CREATE TABLE user_identity(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id CHAR(8) NOT NULL,"
                + " provider VARCHAR NOT NULL, provider_subject VARCHAR NOT NULL, email VARCHAR,"
                + " created TIMESTAMP DEFAULT CURRENT_TIMESTAMP, modified TIMESTAMP DEFAULT CURRENT_TIMESTAMP,"
                + " UNIQUE(user_id,provider), UNIQUE(provider,provider_subject))");
        sql.update("INSERT INTO user_account VALUES (1,?,'REGULAR','NORMAL','GOOGLE',NULL),"
                + "(2,?,'REGULAR','NORMAL','APPLE',NULL)", FIRST, SECOND);
        sql.update("INSERT INTO user_identity(user_id,provider,provider_subject) VALUES "
                + "(?,'GOOGLE','subject-A'),(?,'APPLE','subject-B')", FIRST, SECOND);
        var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(UserAccountMapper.class);
        config.addMapper(UserIdentityMapper.class);
        config.addMapper(UserLoginRecordMapper.class);
        new ResourceDatabasePopulator(new ClassPathResource("sql/user-login-record.sql")).execute(pool);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var accounts = session.getMapper(UserAccountMapper.class);
        var identities = session.getMapper(UserIdentityMapper.class);
        setField(support, "accounts", accounts);
        setField(support, "identities", identities);
        var manager = new JdbcTransactionManager(pool);
        service = new AccountIdentityServiceImpl(identities, support, tokens, sessions, manager);
        var accountService = new AccountServiceImpl();
        setField(accountService, "accounts", accounts);
        setField(accountService, "identities", identities);
        setField(accountService, "identityBindings", support);
        setField(login, "loginRecords", session.getMapper(UserLoginRecordMapper.class));
        setField(login, "accounts", accountService);
        setField(login, "bindings", support);
        setField(login, "userTransactionManager", manager);
        setField(login, "tokens", tokens);
        setField(login, "avatars", avatars);
        setField(login, "loginSessions", sessions);
        setField(login, "presence", mock(UserPresenceService.class));
        setField(login, "countries", mock(CountryLookup.class));
        setField(login, "imAccounts", mock(ImAccountService.class));
        when(sessions.matchesCurrent(anyString(), eq("active"))).thenReturn(true);
        when(tokens.facebookProfile(anyString(), any())).thenAnswer(call -> call.getArgument(1));
        when(tokens.verify(any(), anyString())).thenAnswer(call -> {
            // 禁止在持有数据库连接时调用外部授权平台。
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return new PlatformIdentityDTO("subject-" + call.getArgument(1), null, null, "same@example.com");
        });
    }

    /** 关闭本次测试的连接池。 */
    @AfterEach
    void close() {
        pool.close();
    }

    /** 三个平台独立，同邮箱、跨平台同号均不作为合并账号依据。 */
    @Test
    void allPlatformsSignInToTheSameAccountAndFirstMethodMayBeRemoved() {
        assertEquals(List.of(new IdentityBinding(GOOGLE, true, false), new IdentityBinding(FACEBOOK, false, false),
                new IdentityBinding(APPLE, false, false)), service.list(FIRST));
        service.bind(FIRST, "active", FACEBOOK, "A");
        service.bind(FIRST, "active", APPLE, "A");
        service.bind(FIRST, "active", APPLE, "A");
        assertTrue(service.list(FIRST).stream().allMatch(IdentityBinding::canUnbind));
        verify(sessions, never()).issue(any(), any());
        when(sessions.issue(eq(FIRST), any())).thenAnswer(call -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            return new LoginSessions.Issued("access", "refresh", 60, 120, 1L, FIRST, "active");
        });
        assertFalse(login.hasThirdPartyLogin("device"));
        for (var method : LoginMethod.PROVIDERS) {
            assertEquals(FIRST, signIn(method, "A"));
            assertTrue(login.hasThirdPartyLogin("device"));
        }
        // 同一设备每次登录都追加，记录实际使用的平台，不能沿用注册时的 Google。
        assertEquals(LoginMethod.PROVIDERS.stream().map(Enum::name).toList(), sql.queryForList(
                "SELECT login_method FROM user_login_record WHERE user_id=? AND device_id='device'"
                        + " AND device_model IS NULL AND os_version IS NULL ORDER BY id", String.class, FIRST));
        assertEquals(FIRST, signIn(GOOGLE, "A"));
        assertEquals(4, sql.queryForObject("SELECT COUNT(*) FROM user_login_record", Integer.class));
        assertFalse(login.hasThirdPartyLogin("DEVICE"));
        assertFalse(login.hasThirdPartyLogin("second-device"));
        login.login(new LoginCommand("APPLE", "A"),
                new ClientStamp("second-device", "1", "IOS", "en", "iPhone 15", "18.2"), "127.0.0.1");
        assertEquals("APPLE", sql.queryForObject("""
                SELECT login_method FROM user_login_record WHERE user_id=? AND device_id='second-device'
                  AND platform='IOS' AND app_version='1' AND client_language='en' AND login_ip='127.0.0.1'
                  AND device_model='iPhone 15' AND os_version='18.2' AND created IS NOT NULL AND modified IS NOT NULL
                """, String.class, FIRST));
        assertTrue(login.hasThirdPartyLogin("second-device"));
        assertTrue(login.hasThirdPartyLogin("device"));
        service.unbind(FIRST, "active", GOOGLE);
        service.unbind(FIRST, "active", GOOGLE);
        service.bind(SECOND, "active", GOOGLE, "A");
        assertEquals(SECOND, owner(GOOGLE, "A"));
        assertEquals("GOOGLE", sql.queryForObject("SELECT login_method FROM user_account WHERE user_id=?", String.class, FIRST));
        verify(sessions, never()).revokeCurrent(any(), any());
    }

    /** 已被占用的身份优先拒绝，不暴露另一账号的资料，也不改变任何绑定。 */
    @Test
    void neverTakesOverAnotherUsersIdentity() {
        service.bind(FIRST, "active", APPLE, "C");
        service.bind(SECOND, "active", FACEBOOK, "D");
        expect(ErrorCode.IDENTITY_IN_USE, () -> service.bind(SECOND, "active", GOOGLE, "A"));
        expect(ErrorCode.IDENTITY_IN_USE, () -> service.bind(FIRST, "active", FACEBOOK, "D"));
        expect(ErrorCode.IDENTITY_ALREADY_BOUND, () -> service.bind(FIRST, "active", GOOGLE, "other"));
        sql.update("UPDATE user_account SET status='BANNED' WHERE user_id=?", SECOND);
        expect(ErrorCode.IDENTITY_IN_USE, () -> service.bind(FIRST, "active", APPLE, "B"));
        assertEquals(SECOND, owner(APPLE, "B"));
        assertEquals(FIRST, owner(APPLE, "C"));
        assertEquals(FIRST, owner(GOOGLE, "A"));
        verify(sessions, never()).issue(any(), any());
    }

    /** 账号资格需要在账号锁内复核，失效的会话和平台凭证都不能写入。 */
    @Test
    void rejectsInvalidProviderSessionOrAccount() {
        expect(ErrorCode.BAD_REQUEST, () -> service.bind(FIRST, "active", LoginMethod.GUEST, "A"));
        expect(ErrorCode.BAD_REQUEST, () -> service.unbind(FIRST, "active", LoginMethod.GUEST));
        expect(ErrorCode.SESSION_REVOKED, () -> service.bind(FIRST, "old", FACEBOOK, "E"));
        expect(ErrorCode.SESSION_REVOKED, () -> service.unbind(FIRST, "old", GOOGLE));
        when(tokens.verify(APPLE, "invalid")).thenThrow(new BizException(ErrorCode.AUTH_FAILED));
        expect(ErrorCode.AUTH_FAILED, () -> service.bind(FIRST, "active", APPLE, "invalid"));
        sql.update("UPDATE user_account SET status='BANNED' WHERE user_id=?", FIRST);
        expect(ErrorCode.BANNED, () -> service.bind(FIRST, "active", FACEBOOK, "F"));
        sql.update("UPDATE user_account SET status='CANCELLED' WHERE user_id=?", FIRST);
        expect(ErrorCode.UNAUTHORIZED, () -> service.bind(FIRST, "active", FACEBOOK, "F"));
        assertEquals(1, service.list(FIRST).stream().filter(IdentityBinding::bound).count());
    }

    /** 不同用户可以同时通过预检，强制二者在真正写库前汇合，验证唯一键冲突后的归属复核。 */
    @Test
    void racingUsersCannotShareAnIdentity() throws Exception {
        var inserting = new CyclicBarrier(2);
        doAnswer(call -> {
            inserting.await(5, TimeUnit.SECONDS);
            return call.callRealMethod();
        }).when(support).bind(anyString(), eq(FACEBOOK), anyString(), anyString());
        race(() -> service.bind(FIRST, "active", FACEBOOK, "X"),
                () -> service.bind(SECOND, "active", FACEBOOK, "X"), ErrorCode.IDENTITY_IN_USE);
        assertTrue(List.of(FIRST, SECOND).contains(owner(FACEBOOK, "X")));
    }

    /** 同一人并发绑定不同平台号，只有一个能占据该平台。 */
    @Test
    void onlyOneSubjectPerPlatform() throws Exception {
        race(() -> service.bind(FIRST, "active", FACEBOOK, "X"),
                () -> service.bind(FIRST, "active", FACEBOOK, "Y"), ErrorCode.IDENTITY_ALREADY_BOUND);
        assertEquals(2, service.list(FIRST).stream().filter(IdentityBinding::bound).count());
    }

    /** 连续解绑三个平台，即使沿用首次查询的按钮状态，也只能成功解除前两个。 */
    @ParameterizedTest
    @EnumSource(value = LoginMethod.class, names = {"GOOGLE", "APPLE", "FACEBOOK"})
    void lastProviderCannotBeRemoved(LoginMethod last) {
        service.bind(FIRST, "active", FACEBOOK, "A");
        service.bind(FIRST, "active", APPLE, "A");
        var initial = service.list(FIRST);
        assertTrue(initial.stream().allMatch(IdentityBinding::canUnbind));
        for (var binding : initial) {
            if (binding.method() != last) {
                service.unbind(FIRST, "active", binding.method());
                // 对已解除的平台重试仍成功，不影响剩下的绑定。
                service.unbind(FIRST, "active", binding.method());
            }
        }
        expect(ErrorCode.IDENTITY_LAST_REQUIRED, () -> service.unbind(FIRST, "active", last));
        assertEquals(List.of(new IdentityBinding(last, true, false)),
                service.list(FIRST).stream().filter(IdentityBinding::bound).toList());
        assertEquals(FIRST, owner(last, "A"));
    }

    /** 游客不能登录正式账号，异常的游客记录不能让最后一个第三方平台变得可解绑。 */
    @Test
    void guestRowDoesNotProvideAnotherLoginMethod() {
        sql.update("INSERT INTO user_identity(user_id,provider,provider_subject) VALUES (?,'GUEST','guest')", FIRST);
        assertEquals(new IdentityBinding(GOOGLE, true, false), service.list(FIRST).getFirst());
        expect(ErrorCode.IDENTITY_LAST_REQUIRED, () -> service.unbind(FIRST, "active", GOOGLE));
        assertEquals(FIRST, owner(GOOGLE, "A"));
    }

    /** 两次解绑同时开始，也必须留下一个平台。 */
    @Test
    void simultaneousUnbindsKeepOneIdentity() throws Exception {
        service.bind(FIRST, "active", APPLE, "C");
        race(() -> service.unbind(FIRST, "active", GOOGLE),
                () -> service.unbind(FIRST, "active", APPLE), ErrorCode.IDENTITY_LAST_REQUIRED);
        assertEquals(1, service.list(FIRST).stream().filter(IdentityBinding::bound).count());
        assertTrue(service.list(FIRST).stream().noneMatch(IdentityBinding::canUnbind));
    }

    /** 登录读过原绑定后，在头像转存阶段解绑并换人，旧请求不能签发或跟随新归属。 */
    @Test
    void staleLoginCannotFollowReassignedIdentity() {
        service.bind(FIRST, "active", FACEBOOK, "X");
        when(avatars.store(any())).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            service.unbind(FIRST, "active", GOOGLE);
            service.bind(SECOND, "active", GOOGLE, "A");
            return null;
        });
        expect(ErrorCode.AUTH_FAILED, () -> signIn(GOOGLE, "A"));
        verify(sessions, never()).issue(any(), any());
    }

    /** 平台号解绑后重新绑定同一个用户，归属没变但旧登录的绑定主键已经失效。 */
    @Test
    void rebindToSameUserDoesNotRevivePreviousLoginAttempt() {
        service.bind(FIRST, "active", FACEBOOK, "X");
        when(avatars.store(any())).thenAnswer(call -> {
            service.unbind(FIRST, "active", GOOGLE);
            service.bind(FIRST, "active", GOOGLE, "A");
            return null;
        });
        expect(ErrorCode.AUTH_FAILED, () -> signIn(GOOGLE, "A"));
        verify(sessions, never()).issue(any(), any());
    }

    /** 正式会话签发失败时，登录记录和登录时间不能单独提交。 */
    @Test
    void failedSignInDoesNotWriteLoginRecord() {
        when(sessions.issue(eq(FIRST), any())).thenThrow(new BizException(ErrorCode.AUTH_SERVICE_UNAVAILABLE));
        expect(ErrorCode.AUTH_SERVICE_UNAVAILABLE, () -> signIn(GOOGLE, "A"));
        assertFalse(login.hasThirdPartyLogin("device"));
        assertEquals(0, sql.queryForObject("SELECT COUNT(*) FROM user_account WHERE last_login_at IS NOT NULL", Integer.class));
    }

    /** 通过正常授权入口检验用户号，不依赖注册方式字段。 */
    private String signIn(LoginMethod method, String credential) {
        var client = new ClientStamp("device", "1", "IOS", "en");
        return login.login(new LoginCommand(method.name(), credential), client, "127.0.0.1").account().getUserId();
    }

    /** 按精确平台与平台号验证唯一归属。 */
    private String owner(LoginMethod method, String credential) {
        return sql.queryForObject("SELECT user_id FROM user_identity WHERE provider=? AND provider_subject=?",
                String.class, method.name(), "subject-" + credential);
    }

    /** 并发请求必须一个成功，另一个返回对应业务错误。 */
    private static void race(Runnable first, Runnable second, ErrorCode rejection) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = List.of(first, second).stream().map(operation -> pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                try {
                    operation.run();
                    return 0;
                } catch (BizException ex) {
                    return ex.errorCode().code();
                }
            })).toList();
            var results = List.of(tasks.get(0).get(10, TimeUnit.SECONDS), tasks.get(1).get(10, TimeUnit.SECONDS));
            assertTrue(results.contains(0));
            assertTrue(results.contains(rejection.code()));
        }
    }

    /** 校验错误类型，避免把其他异常误判成业务拒绝。 */
    private static void expect(ErrorCode expected, Runnable action) {
        assertEquals(expected, assertThrows(BizException.class, action::run).errorCode());
    }
}
