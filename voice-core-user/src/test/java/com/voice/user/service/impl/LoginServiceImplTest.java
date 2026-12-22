package com.voice.user.service.impl;

import com.voice.config.service.CountryService;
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
import com.voice.user.service.AccountService;
import com.voice.user.service.UserPresenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 顶号和退出时踢声网连接。失败不挡登录。
 *
 * @author scx
 */
class LoginServiceImplTest {
    private final AccountService accounts = mock(AccountService.class);
    private final LoginSessions loginSessions = mock(LoginSessions.class);
    private final SessionManager sessions = mock(SessionManager.class);
    private final UserPresenceService presence = mock(UserPresenceService.class);
    private final CountryLookup countries = mock(CountryLookup.class);
    private final CountryService countryCatalog = mock(CountryService.class);
    private final ImAccountService imAccounts = mock(ImAccountService.class);
    private final LoginServiceImpl logins = new LoginServiceImpl();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(logins, "accounts", accounts);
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
        var registration = new AccountRegistration(mapper, stats, mock(RegistrationQuota.class),
                mock(AccountIdentitySupport.class), mock(com.voice.config.service.SensitiveWordService.class), imAccounts);
        var guest = registration.saveGuest("device-1", "1.1.1.1");
        assertEquals(AccountType.GUEST.name(), guest.getAccountType());
        verify(stats).insertIgnore(eq(guest.getUserId()), any());
        org.mockito.Mockito.verifyNoInteractions(imAccounts);
        var command = new com.voice.user.model.command.RegularAccountCommand();
        command.setProvider(LoginMethod.GOOGLE.name());
        var regular = registration.saveRegular(command);
        verify(imAccounts).enqueue(regular.getUserId());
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
        verify(accounts).cancel("37261948");
        org.mockito.Mockito.verifyNoInteractions(imAccounts);
    }

    @Test
    void loginDisconnectsPreviousImEvenIfAgoraFails() {
        var tokens = mock(IdentityTokenManager.class);
        ReflectionTestUtils.setField(logins, "tokens", tokens);
        ReflectionTestUtils.setField(logins, "avatars", mock(PlatformAvatarImporter.class));
        when(tokens.verify(LoginMethod.GOOGLE, "identity")).thenReturn(new PlatformIdentityDTO("id", null, null, null));
        when(accounts.saveRegular(any())).thenReturn(account());
        doThrow(new RuntimeException("agora")).when(imAccounts).disconnectQuietly("37261948");
        assertDoesNotThrow(() -> logins.login(new LoginCommand("GOOGLE", "identity"),
                new ClientStamp("device-1", "1.0.0", "IOS", "en"), "1.1.1.1"));
        verify(imAccounts).disconnectQuietly("37261948");
        verify(presence).invalidateByReplace("37261948", "sid");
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
        verify(accounts).cancel(account.getUserId());
        verify(imAccounts).removeQuietly("37261948");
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
