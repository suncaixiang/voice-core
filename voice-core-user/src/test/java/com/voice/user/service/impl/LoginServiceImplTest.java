package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.config.service.CountryService;
import com.voice.user.dao.UserLoginRecordMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dto.ClientStamp;
import com.voice.user.dto.PlatformIdentityDTO;
import com.voice.user.enums.LoginMethod;
import com.voice.user.manager.IdentityTokenManager;
import com.voice.user.manager.PlatformAvatarImporter;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.im.service.ImAccountService;
import com.voice.user.manager.CountryLookup;
import com.voice.user.manager.LoginSessions;
import com.voice.user.manager.SessionManager;
import com.voice.user.model.command.LoginCommand;
import com.voice.user.model.LoginIdentity;
import com.voice.user.service.AccountService;
import com.voice.user.service.UserPresenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录签发前的绑定复核，以及顶号、退出和注销时的会话处理。
 *
 * @author scx
 */
class LoginServiceImplTest {
    /** 平台授权结果由用例指定，签发前仍需校验绑定。 */
    private final IdentityTokenManager tokens = mock(IdentityTokenManager.class);
    private final AccountService accounts = mock(AccountService.class);
    private final LoginSessions loginSessions = mock(LoginSessions.class);
    private final SessionManager sessions = mock(SessionManager.class);
    private final UserPresenceService presence = mock(UserPresenceService.class);
    private final CountryLookup countries = mock(CountryLookup.class);
    private final CountryService countryCatalog = mock(CountryService.class);
    private final ImAccountService imAccounts = mock(ImAccountService.class);
    /** 观察设备是否记录过正式登录。 */
    private final UserLoginRecordMapper loginRecords = mock(UserLoginRecordMapper.class);
    private final LoginServiceImpl logins = new LoginServiceImpl();

    @BeforeEach
    void inject() {
        // 正式登录使用真实事务同步，在提交前验证绑定并签发会话。
        var manager = new JdbcTransactionManager(new DriverManagerDataSource("jdbc:h2:mem:loginIssue"));
        ReflectionTestUtils.setField(logins, "userTransactionManager", manager);
        ReflectionTestUtils.setField(logins, "bindings", mock(AccountIdentitySupport.class));
        ReflectionTestUtils.setField(logins, "tokens", tokens);
        ReflectionTestUtils.setField(logins, "avatars", mock(PlatformAvatarImporter.class));
        ReflectionTestUtils.setField(logins, "accounts", accounts);
        ReflectionTestUtils.setField(logins, "loginRecords", loginRecords);
        ReflectionTestUtils.setField(logins, "loginSessions", loginSessions);
        ReflectionTestUtils.setField(logins, "sessions", sessions);
        ReflectionTestUtils.setField(logins, "presence", presence);
        ReflectionTestUtils.setField(logins, "countries", countries);
        ReflectionTestUtils.setField(logins, "countryCatalog", countryCatalog);
        ReflectionTestUtils.setField(logins, "imAccounts", imAccounts);
        when(sessions.withGuestLock(eq("device-1"), any())).thenAnswer(invocation ->
                ((java.util.function.Supplier<?>) invocation.getArgument(1)).get());
        var guest = account();
        guest.setAccountType(AccountType.GUEST.name());
        guest.setRegisterDeviceId("device-1");
        when(accounts.getByUserId("37261948")).thenReturn(guest);
        when(accounts.getActiveGuest("device-1")).thenReturn(guest);
        when(loginSessions.issue(eq("37261948"), any())).thenReturn(
                new LoginSessions.Issued("access", "refresh", 1800, 2592000, 1L, "37261948", "sid"));
        when(loginSessions.matchesCurrent("37261948", "sid")).thenReturn(true);
        when(loginSessions.matchesCurrent("37261948", null)).thenReturn(true);
        when(countries.lookup(any())).thenReturn(null);
    }

    /** 新游客只有业务账号及统计，正式账号仍投递 IM 注册。 */
    @Test
    void onlyRegularRegistrationEnqueuesIm() {
        var mapper = mock(com.voice.user.dao.UserAccountMapper.class);
        var stats = mock(com.voice.user.dao.UserStatisticsMapper.class);
        var identities = mock(AccountIdentitySupport.class);
        when(identities.bind(any(), eq(LoginMethod.GOOGLE), any(), any())).thenAnswer(call ->
                new LoginIdentity(1L, call.getArgument(0)));
        var registration = new AccountRegistration(mapper, stats, mock(RegistrationQuota.class),
                identities, mock(com.voice.config.service.SensitiveWordService.class), imAccounts);
        var guest = registration.saveGuest("device-1", "1.1.1.1");
        assertEquals(AccountType.GUEST.name(), guest.getAccountType());
        verify(stats).insertIgnore(eq(guest.getUserId()), any());
        org.mockito.Mockito.verifyNoInteractions(imAccounts);
        var command = new com.voice.user.model.command.RegularAccountCommand();
        command.setProvider(LoginMethod.GOOGLE);
        var regular = registration.saveRegular(command);
        verify(imAccounts).enqueue(regular.userId());
    }

    /** 注销已查到游客，但取得设备锁时转正先完成，保留原登录凭证。 */
    @Test
    void staleGuestCancellationDoesNotRevokeUpgradedSession() {
        var guest = accounts.getActiveGuest("device-1");
        when(accounts.getActiveGuest("device-1")).thenReturn(null);
        assertEquals(ErrorCode.CONFLICT, assertThrows(BizException.class, () -> logins.cancel(guest)).errorCode());
        verify(loginSessions, never()).revoke(any());
        verify(accounts, never()).cancel(any(), any());
    }

    /** 游客登录仍替换在线会话，退出和注销也不调用 IM。 */
    @Test
    void guestLifecycleSkipsIm() {
        logins.login(new LoginCommand("GUEST", null), new ClientStamp("device-1", "1.0.0", "IOS", "en"), "1.1.1.1");
        verify(presence).invalidateByReplace("37261948", "sid");
        var guest = accounts.getActiveGuest("device-1");
        when(loginSessions.revokeCurrent("37261948", "sid")).thenReturn(true);
        logins.logout(guest, "sid");
        logins.cancel(guest);
        verify(accounts).cancel("37261948", AccountType.GUEST);
        org.mockito.Mockito.verifyNoInteractions(loginRecords);
        org.mockito.Mockito.verifyNoInteractions(imAccounts);
    }

    @Test
    void loginDisconnectsPreviousImEvenIfAgoraFails() {
        when(tokens.verify(LoginMethod.GOOGLE, "identity")).thenReturn(new PlatformIdentityDTO("id", null, null, null));
        var created = new LoginIdentity(1L, "37261948");
        when(accounts.saveRegular(any())).thenReturn(created);
        when(accounts.getByUserId(created.userId())).thenReturn(account());
        // 初次注册也会在签发前复核绑定归属，使用真实事务同步验证签发流程。
        when(accounts.getIdentity(LoginMethod.GOOGLE, "id")).thenReturn(null, created);
        doThrow(new RuntimeException("agora")).when(imAccounts).disconnectQuietly("37261948");
        assertDoesNotThrow(() -> logins.login(new LoginCommand("GOOGLE", "identity"),
                new ClientStamp("device-1", "1.0.0", "IOS", "en"), "1.1.1.1"));
        verify(loginRecords).recordLogin("37261948", LoginMethod.GOOGLE,
                new ClientStamp("device-1", "1.0.0", "IOS", "en"), "1.1.1.1");
        verify(imAccounts).disconnectQuietly("37261948");
        verify(presence).invalidateByReplace("37261948", "sid");
    }

    /** 注册已提交但首登签发前发生解绑重绑，拒绝复用同用户的新绑定。 */
    @Test
    void firstLoginChecksTheInsertedBinding() {
        when(tokens.verify(LoginMethod.APPLE, "identity")).thenReturn(new PlatformIdentityDTO("subject", null, null, null));
        when(accounts.getIdentity(LoginMethod.APPLE, "subject")).thenReturn(null, new LoginIdentity(2L, "37261948"));
        when(accounts.saveRegular(any())).thenReturn(new LoginIdentity(1L, "37261948"));
        when(accounts.getByUserId("37261948")).thenReturn(account());
        var failure = assertThrows(BizException.class,
                () -> logins.login(new LoginCommand("APPLE", "identity"), new ClientStamp("device-1", "1", "IOS", "en"), "1.1.1.1"));
        assertEquals(ErrorCode.AUTH_FAILED, failure.errorCode());
        verify(loginSessions, never()).issue(any(), any());
    }

    @Test
    void loginBetweenRevocationAndRemoteKickIsPreserved() {
        when(loginSessions.revokeCurrent("37261948", "sid")).thenReturn(true);
        when(loginSessions.matchesCurrent("37261948", null)).thenReturn(false);
        logins.logout(account(), "sid");
        org.mockito.Mockito.verifyNoInteractions(imAccounts);
    }

    @Test
    void logoutDisconnectsIm() {
        when(loginSessions.revokeCurrent("37261948", "sid")).thenReturn(true);
        logins.logout(account(), "sid");
        verify(imAccounts).disconnectQuietly("37261948");
    }

    /** 被顶替的登录退出时不能再踢新设备。 */
    @Test
    void replacedLoginCannotDisconnectNewDevice() {
        logins.logout(account(), "old");
        verify(loginSessions).revokeCurrent("37261948", "old");
        org.mockito.Mockito.verifyNoInteractions(presence, imAccounts);
    }

    @Test
    void cancelRemovesImUser() {
        UserAccountDO account = account();
        logins.cancel(account);
        verify(accounts).cancel(account.getUserId(), AccountType.REGULAR);
        verify(imAccounts).removeQuietly("37261948");
    }

    /** 注销事务提交期间重新登录也不会留下可刷新的会话。 */
    @Test
    void cancelRevokesConcurrentLogin() {
        when(loginSessions.matchesCurrent("37261948", null)).thenReturn(false);
        logins.cancel(account());
        verify(loginSessions, org.mockito.Mockito.times(2)).revoke("37261948");
        verify(presence, org.mockito.Mockito.times(2)).invalidateByLogout("37261948");
    }

    /** 首次撤销成功后，提交后的 Redis 复核失败仍须尝试清理声网账号。 */
    @Test
    void cancellationRemainsSuccessfulIfFinalSessionCheckFails() {
        when(loginSessions.matchesCurrent("37261948", null)).thenThrow(new IllegalStateException());
        assertDoesNotThrow(() -> logins.cancel(account()));
        verify(accounts).cancel("37261948", AccountType.REGULAR);
        verify(imAccounts).removeQuietly("37261948");
    }

    /** 三方登录记录只影响前端展示，服务端仍能正常复用游客或创建新游客。 */
    @Test
    void guestLoginIgnoresThirdPartyHistory() {
        when(loginRecords.hasThirdPartyLogin("device-1")).thenReturn(true);
        var client = new ClientStamp("device-1", "1", "IOS", "en");
        var command = new LoginCommand("GUEST", null);
        var guest = accounts.getActiveGuest("device-1");
        assertEquals(guest, logins.login(command, client, "1.1.1.1").account());
        when(accounts.getActiveGuest("device-1")).thenReturn(null);
        when(accounts.saveGuest("device-1", "1.1.1.1")).thenReturn(guest);
        assertEquals(guest, logins.login(command, client, "1.1.1.1").account());
        org.mockito.Mockito.verifyNoInteractions(loginRecords);
    }

    /** 迟到签发被数据库注销状态拒绝时只撤销本次登录。 */
    @Test
    void loginCannotReviveCancelledUser() {
        doThrow(new com.voice.common.error.BizException(com.voice.common.error.ErrorCode.UNAUTHORIZED))
                .when(accounts).markLastLoginAt("37261948");
        assertThrows(BizException.class,
                () -> logins.login(new LoginCommand("GUEST", null),
                        new ClientStamp("device-1", "1", "IOS", "en"), "1.1.1.1"));
        verify(loginSessions).revokeCurrent("37261948", "sid");
    }

    private static UserAccountDO account() {
        UserAccountDO account = new UserAccountDO();
        account.setId(9L);
        account.setAccountType(AccountType.REGULAR.name());
        account.setUserId("37261948");
        account.setStatus(AccountStatus.NORMAL.name());
        return account;
    }
}
