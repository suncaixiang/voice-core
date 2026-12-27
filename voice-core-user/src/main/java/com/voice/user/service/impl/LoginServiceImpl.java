package com.voice.user.service.impl;

import com.voice.user.bo.LoginResultBO;
import com.voice.user.dao.UserLoginRecordMapper;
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
import com.voice.user.model.LoginIdentity;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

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
    /** 记录正式账号实际使用的登录平台和设备。 */
    @Resource
    private UserLoginRecordMapper loginRecords;
    /** 与绑定、解绑共用的正式账号行锁。 */
    @Resource
    private AccountIdentitySupport bindings;
    /** 仅最终核对归属和签发会话时开启短事务。 */
    @Resource
    private PlatformTransactionManager userTransactionManager;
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

    /** 登录页只查询三方登录记录，无需查询账号、绑定或会话。 */
    @Override
    public boolean hasThirdPartyLogin(String deviceId) {
        return loginRecords.hasThirdPartyLogin(deviceId);
    }

    /**
     * 登录。没有可登录的账号时在这里注册。
     *
     * @param command 登录方式和身份令牌
     * @param client 设备号用于识别登录设备，版本、平台和语言用于会话信息
     * @param ip 客户端 IP
     * @return 新凭证和账号
     */
    @Override
    public LoginResultBO login(LoginCommand command, ClientStamp client, String ip) {
        LoginMethod loginMethod = LoginMethod.parse(command.method());
        ClientStamp stamp = checkedClient(client);
        if (loginMethod == LoginMethod.GUEST) {
            return guest(stamp, ip);
        }
        // 平台用户号以服务端校验为准，不采用客户端自己传的号。
        var verified = tokens.verify(loginMethod, command.identityToken());
        var original = accounts.getIdentity(loginMethod, verified.subject());
        // 平台资料和头像转存都在加锁之前完成，不让网络请求阻塞解绑。
        var profile = withAvatar(loginMethod, command, verified);
        var identity = original != null ? original : register(loginMethod, profile, stamp.deviceId(), ip);
        var account = accounts.getByUserId(identity.userId());
        if (account == null) {
            throw new BizException(ErrorCode.AUTH_FAILED);
        }
        String avatar = original == null ? null : importMissingAvatar(account, profile);
        var issued = new TransactionTemplate(userTransactionManager).execute(tx -> {
            bindings.lockRegular(identity.userId());
            // 比较绑定主键和用户号。即使同一人解绑后重新绑定，旧请求也不能签发。
            if (!identity.equals(accounts.getIdentity(loginMethod, verified.subject()))) {
                throw new BizException(ErrorCode.AUTH_FAILED);
            }
            if (avatar != null) {
                accounts.publishAvatar(account, avatar);
            }
            if (original != null) {
                accounts.rememberProviderEmail(identity.id(), profile.email());
            }
            // 账号可绑定多个平台，只记录本次实际验签通过的方式，签发失败时随事务回滚。
            accounts.markLastLoginAt(identity.userId());
            loginRecords.recordLogin(identity.userId(), loginMethod, stamp, ip);
            return issueRegular(identity.userId(), stamp);
        });
        // 事务未返回凭证时不能继续清理此前的在线状态。
        if (issued == null) {
            throw new BizException(ErrorCode.BUSY);
        }
        return finishLogin(account, issued, ip);
    }

    /** 首次注册已经处理过头像，老账号仅在没有公开图时下载。 */
    private String importMissingAvatar(UserAccountDO account, PlatformIdentityDTO profile) {
        if (account.getAvatarKey() != null && !account.getAvatarKey().isBlank()) {
            return null;
        }
        return avatars.store(profile.avatarUrl());
    }

    /** 注册以本次插入的绑定为准。只有登录入口可在并发注册时使用已建立的身份。 */
    private LoginIdentity register(LoginMethod method, PlatformIdentityDTO profile, String device, String ip) {
        RegularAccountCommand creating = new RegularAccountCommand();
        creating.setProvider(method);
        creating.setSubject(profile.subject());
        creating.setEmail(profile.email());
        creating.setNickname(profile.nickname());
        creating.setAvatarKey(avatars.store(profile.avatarUrl()));
        creating.setDeviceId(device);
        creating.setIp(ip);
        try {
            return accounts.saveRegular(creating);
        } catch (DuplicateKeyException ex) {
            var winner = accounts.getIdentity(method, profile.subject());
            if (winner == null) {
                throw new BizException(ErrorCode.BUSY, ErrorCode.BUSY.message(), ex);
            }
            return winner;
        }
    }

    /** 身份及登录记录写入后再签发凭证，提交失败时撤销本次签发。 */
    private LoginSessions.Issued issueRegular(String userId, ClientStamp stamp) {
        var issued = loginSessions.issue(userId, stamp);
        // Redis 不参与数据库回滚，不能让提交异常的登录继续持有会话。
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    loginSessions.revokeCurrent(userId, issued.sessionId());
                }
            }
        });
        return issued;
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
        String userId = account.getUserId();
        if (AccountType.GUEST.matches(account.getAccountType())) {
            // 游客转正保留原凭证，迟到的注销请求在撤销凭证前也必须与转正互斥。
            var guest = accounts.getByUserId(userId);
            if (guest == null || !AccountType.GUEST.matches(guest.getAccountType())) {
                throw new BizException(ErrorCode.CONFLICT);
            }
            sessions.withGuestLock(guest.getRegisterDeviceId(), () -> {
                var current = accounts.getActiveGuest(guest.getRegisterDeviceId());
                if (current == null || !userId.equals(current.getUserId())) {
                    throw new BizException(ErrorCode.CONFLICT);
                }
                cancelAccount(userId, AccountType.GUEST);
                return null;
            });
            return;
        }
        cancelAccount(userId, AccountType.REGULAR);
        imAccounts.removeQuietly(userId);
    }

    /** 先废掉凭证，撤销失败时保留账号供客户端重试。 */
    private void cancelAccount(String userId, AccountType type) {
        loginSessions.revoke(userId);
        presence.invalidateByLogout(userId);
        accounts.cancel(userId, type);
        revokeConcurrentLogin(userId);
    }

    /** 注销已提交，补撤销期间 Redis 故障不能阻断 IM 删除或向客户端误报注销失败。 */
    private void revokeConcurrentLogin(String userId) {
        try {
            // 在首次撤销与提交之间签发的凭证也必须失效。提交后到达的登录由登录时间条件更新拦截。
            if (!loginSessions.matchesCurrent(userId, null)) {
                loginSessions.revoke(userId);
                presence.invalidateByLogout(userId);
            }
        } catch (RuntimeException ex) {
            // 业务请求和长连接握手仍会复核数据库账号状态。
            LOG.warn("注销后复核并发会话失败 userId={} type={}", userId, ex.getClass().getSimpleName());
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
            var issued = loginSessions.issue(account.getUserId(), client);
            try {
                // 游客只更新最近登录时间，不写三方登录记录。
                accounts.markLastLoginAt(account.getUserId());
            } catch (RuntimeException ex) {
                // 只撤销本次未能完成的登录，不影响更晚的设备。
                loginSessions.revokeCurrent(account.getUserId(), issued.sessionId());
                throw ex;
            }
            return finishLogin(account, issued, ip);
        });
    }

    /** 数据库锁释放后再处理在线状态、声网和国家预填，避免外部请求阻塞身份变更。 */
    private LoginResultBO finishLogin(UserAccountDO account, LoginSessions.Issued issued, String ip) {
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
     * 设备号来自请求头 X-Device-Id，长度限制在 1 到 128。
     */
    private static ClientStamp checkedClient(ClientStamp client) {
        String deviceId = client == null ? null : client.deviceId();
        // 设备号用来认游客和占名额，空的或超长的都不能当一台设备。
        if (deviceId == null || deviceId.isBlank() || deviceId.strip().length() > 128) {
            throw new BizException(ErrorCode.BAD_REQUEST, "设备号不正确");
        }
        return new ClientStamp(deviceId.strip(), client.appVersion(), client.platform(), client.language(),
                client.deviceModel(), client.osVersion());
    }

}
