package com.voice.user.service.impl;

import com.voice.user.bo.LoginResultBO;
import com.voice.user.dto.ClientStamp;
import com.voice.user.model.command.LoginCommand;
import com.voice.user.model.dto.RefreshResult;
import com.voice.user.dto.PlatformIdentityDTO;
import com.voice.user.manager.IdentityTokenManager;
import com.voice.user.manager.LoginSessions;
import com.voice.user.manager.SessionManager;
import com.voice.user.service.LoginService;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserIdentityDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.LoginMethod;
import com.voice.user.manager.PlatformAvatarImporter;
import com.voice.user.model.command.RegularAccountCommand;
import com.voice.config.service.CountryService;
import com.voice.user.manager.CountryLookup;
import com.voice.user.service.AccountService;
import com.voice.user.im.service.ImAccountService;
import com.voice.user.service.UserPresenceService;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 登录、刷新凭证、退出和注销。
 *
 * @author scx
 */
@Service
public class LoginServiceImpl implements LoginService {
    /** 顶号失败只记日志。 */
    private static final Logger LOG = LoggerFactory.getLogger(LoginServiceImpl.class);
    @Resource
    private AccountService accounts;
    @Resource
    private IdentityTokenManager tokens;
    @Resource
    private SessionManager sessions;
    @Resource
    private LoginSessions loginSessions;
    /** 新登录和退出时清掉旧连接并踢人。 */
    @Resource
    private UserPresenceService presence;
    @Resource
    private PlatformAvatarImporter avatars;
    /** 按 IP 查国家，只用于本次登录的预填。 */
    @Resource
    private CountryLookup countries;
    /** 预填国家必须是已启用的二位代码，否则留空。 */
    @Resource
    private CountryService countryCatalog;
    /** 顶号、退出和注销时处理声网连接。失败不挡登录。 */
    @Resource
    private ImAccountService imAccounts;

    /**
     * 登录。没有可登录的账号时在这里注册。
     *
     * @param command 登录方式和身份令牌
     * @param client 设备、版本、平台和语言，只作会话辅助信息
     * @param ip 客户端 IP
     * @return 新凭证和账号
     */
    @Override
    public LoginResultBO login(LoginCommand command, ClientStamp client, String ip) {
        LoginMethod loginMethod = method(command.method());
        String device = device(client == null ? null : client.deviceId());
        ClientStamp stamp = new ClientStamp(device, client == null ? "" : client.appVersion(), client == null ? "" : client.platform(), client == null ? "" : client.language());
        if (loginMethod == LoginMethod.GUEST) {
            return guest(stamp, ip);
        }
        // 平台用户号以服务端校验为准，不采用客户端自己传的号。
        PlatformIdentityDTO profile = tokens.verify(loginMethod, command.identityToken());
        UserIdentityDO identity = accounts.getIdentity(loginMethod.name(), profile.subject());
        if (identity != null) {
            UserAccountDO bound = accounts.getByUserId(identity.getUserId());
            if (bound == null || AccountStatus.CANCELLED.matches(bound.getStatus())) {
                // 注销后的绑定删掉，同一个平台号可以注册新账号。
                accounts.removeIdentity(identity.getId());
            } else {
                // 老账号没有头像时，补上这次登录拿到的三方头像。已有头像不覆盖。
                PlatformIdentityDTO hydrated = withAvatar(loginMethod, command, profile);
                usePlatformAvatar(bound, hydrated);
                accounts.rememberProviderEmail(identity.getId(), hydrated.email());
                return issue(bound, stamp, ip);
            }
        }
        try {
            // 新建账号保存平台昵称，并把三方头像转成自己的对象键。
            PlatformIdentityDTO creating = withAvatar(loginMethod, command, profile);
            RegularAccountCommand creatingAccount = new RegularAccountCommand();
            creatingAccount.setProvider(loginMethod.name());
            creatingAccount.setSubject(creating.subject());
            creatingAccount.setEmail(creating.email());
            creatingAccount.setNickname(creating.nickname());
            creatingAccount.setAvatarKey(avatars.store(creating.avatarUrl()));
            creatingAccount.setDeviceId(device);
            creatingAccount.setIp(ip);
            return issue(accounts.saveRegular(creatingAccount), stamp, ip);
        } catch (DuplicateKeyException ex) {
            // 并发时另一个请求先注册成功，改为登录那个账号。
            return issue(existing(loginMethod.name(), profile.subject()), stamp, ip);
        }
    }

    /**
     * 用 Refresh Token 轮换一对新凭证。不重新登录，也不延长会话。
     *
     * @param refreshToken 刷新凭证
     * @return 新的 Access Token 和 Refresh Token
     */
    @Override
    public RefreshResult refresh(String refreshToken) {
        LoginSessions.Issued issued = loginSessions.refresh(refreshToken);
        return new RefreshResult(issued.accessToken(), issued.refreshToken(), issued.expiresIn(), issued.refreshExpiresIn());
    }

    /**
     * 退出当前登录。当前凭证、宽限期内的旧凭证和 Refresh Token 一起失效，账号保留。
     *
     * @param account 当前账号
     * @param sessionId 本次认证的登录编号
     */
    @Override
    public void logout(UserAccountDO account, String sessionId) {
        // 迟到的退出请求也不能关闭新设备的连接。
        if (!loginSessions.revokeCurrent(account.getUserId(), sessionId)) {
            return;
        }
        presence.invalidateByLogout(account.getUserId());
        kickIm(account, null);
    }

    /**
     * 注销当前账号，并让 Redis 里的登录会话立即失效。
     *
     * @param account 当前账号
     */
    @Override
    public void cancel(UserAccountDO account) {
        // 先废掉凭证。会话注销失败时账号保持原状，客户端可以重试。
        loginSessions.revoke(account.getUserId());
        presence.invalidateByLogout(account.getUserId());
        accounts.cancel(account.getUserId());
        // 游客没有 IM 账号，注销业务账号即可。
        if (AccountType.REGULAR.matches(account.getAccountType())) {
            imAccounts.removeQuietly(account.getUserId());
        }
    }

    /**
     * 游客登录。同一设备加锁，避免同时创建两个游客。
     */
    private LoginResultBO guest(ClientStamp client, String ip) {
        return sessions.withGuestLock(client.deviceId(), () -> {
            // 已有正常游客就复用。注销之后，这台设备才可以再创建一个游客。
            UserAccountDO account = accounts.getActiveGuest(client.deviceId());
            if (account == null) {
                account = accounts.saveGuest(client.deviceId(), ip);
            }
            return issue(account, client, ip);
        });
    }

    /**
     * 唯一约束冲突后，取已经绑定成功的账号继续登录。
     */
    private UserAccountDO existing(String method, String subject) {
        UserIdentityDO identity = accounts.getIdentity(method, subject);
        // 唯一键冲突后仍读不到绑定，说明并发还没提交，让客户端稍后再试。
        if (identity == null) {
            throw new BizException(ErrorCode.BUSY);
        }
        UserAccountDO account = accounts.getByUserId(identity.getUserId());
        // 绑定在而账号不在，不能凭空登录，同样按繁忙重试。
        if (account == null) {
            throw new BizException(ErrorCode.BUSY);
        }
        return account;
    }

    /**
     * 签发 Access Token 和 Refresh Token。新登录覆盖旧会话，同一账号不能多设备同时在线。
     */
    private LoginResultBO issue(UserAccountDO account, ClientStamp client, String ip) {
        if (AccountStatus.BANNED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.BANNED);
        }
        if (AccountStatus.CANCELLED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        // 新会话覆盖旧值。上一台设备的凭证立刻失效。
        LoginSessions.Issued issued = loginSessions.issue(account.getUserId(), client);
        accounts.markLastLoginAt(account.getUserId());
        presence.invalidateByReplace(account.getUserId(), issued.sessionId());
        kickIm(account, issued.sessionId());
        return new LoginResultBO(issued.accessToken(), issued.refreshToken(), issued.expiresIn(), issued.refreshExpiresIn(), issued.sessionExpiresAt(), account, suggestedCountry(ip));
    }

    /**
     * 顶号或退出时踢掉声网连接。失败只记日志，不挡登录。
     */
    private void kickIm(UserAccountDO account, String expected) {
        // 游客只需清理业务在线状态，无需为 IM 复查登录会话。
        if (!AccountType.REGULAR.matches(account.getAccountType())) {
            return;
        }
        String userId = account.getUserId();
        try {
            // 旧请求延迟到达时，不能再对新设备发起账号级强退。
            if (loginSessions.matchesCurrent(userId, expected)) {
                imAccounts.disconnectQuietly(userId);
            }
        } catch (RuntimeException ex) {
            // 声网失败不能挡登录，旧设备稍后自己掉线。
            LOG.warn("声网 Chat 强退失败 userId={}", userId);
        }
    }

    /**
     * 按本次登录 IP 给出国家预填。未启用或查不到时为空，不写账号。
     */
    private String suggestedCountry(String ip) {
        String code = countries.lookup(ip);
        // 查不到国家时预填为空，不把空串写给客户端。
        if (code == null || code.isBlank()) {
            return null;
        }
        String alpha2 = code.strip().toUpperCase();
        // 库里有码但国家未启用时不预填，避免用户选到已经下线的国家。
        if (!countryCatalog.enabled(alpha2)) {
            return null;
        }
        return alpha2;
    }

    /**
     * 账号还没有已公开头像时，用本次登录的三方头像补上。
     */
    private void usePlatformAvatar(UserAccountDO account, PlatformIdentityDTO profile) {
        // 已经有公开头像时，这次登录的三方头像不能盖掉用户自己的图。
        if (account.getAvatarKey() != null && !account.getAvatarKey().isBlank()) {
            return;
        }
        String key = avatars.store(profile.avatarUrl());
        accounts.publishAvatar(account, key);
    }

    /**
     * Facebook 访问令牌里没有头像时再向平台要一次。其他登录方式沿用校验结果。
     */
    private PlatformIdentityDTO withAvatar(LoginMethod method, LoginCommand command, PlatformIdentityDTO profile) {
        // 只有 Facebook 访问令牌可能缺头像。已经带了地址就不必再请求。
        if (method != LoginMethod.FACEBOOK || (profile.avatarUrl() != null && !profile.avatarUrl().isBlank())) {
            return profile;
        }
        return tokens.facebookProfile(command.identityToken(), profile);
    }

    /**
     * 只接受 Facebook、Google、Apple 和游客四种登录方式。
     */
    private static LoginMethod method(String method) {
        // 没传登录方式不能默认成游客或某一家平台。
        if (method == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "登录方式不正确");
        }
        try {
            return LoginMethod.valueOf(method.strip().toUpperCase());
        } catch (IllegalArgumentException ex) {
            // 四种方式以外的字符串拒绝，避免写进不存在的绑定。
            throw new BizException(ErrorCode.BAD_REQUEST, "登录方式不正确");
        }
    }

    /**
     * 设备号来自请求头 X-Device-Id，长度限制在 1 到 128。
     */
    private static String device(String deviceId) {
        // 设备号用来认游客和占名额，空的或超长的都不能当一台设备。
        if (deviceId == null || deviceId.isBlank() || deviceId.strip().length() > 128) {
            throw new BizException(ErrorCode.BAD_REQUEST, "设备号不正确");
        }
        return deviceId.strip();
    }

}
