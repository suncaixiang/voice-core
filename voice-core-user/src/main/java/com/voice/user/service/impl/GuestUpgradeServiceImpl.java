package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserIdentityMapper;
import com.voice.user.dao.UserLoginRecordMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dto.PlatformIdentityDTO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.LoginMethod;
import com.voice.user.im.service.ImAccountService;
import com.voice.user.manager.IdentityTokenManager;
import com.voice.user.manager.LoginSessions;
import com.voice.user.manager.SessionManager;
import com.voice.user.model.command.GuestUpgradeCommand;
import com.voice.user.service.GuestUpgradeService;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.BiConsumer;

/**
 * 校验平台归属和注册名额，在原游客的账号锁内完成退房、转正和 IM 登记。
 *
 * @author scx
 */
@Service
public class GuestUpgradeServiceImpl implements GuestUpgradeService {
    /** 只采用平台验签确认的用户号。 */
    @Resource
    private IdentityTokenManager tokens;
    /** 按平台和平台用户号核对全局归属。 */
    @Resource
    private UserIdentityMapper identities;
    /** 正式注册和转正共用绑定写入规则。 */
    @Resource
    private AccountIdentitySupport bindings;
    /** 登记转正使用的三方平台和设备，转正回滚时一并撤销。 */
    @Resource
    private UserLoginRecordMapper loginRecords;
    /** 原游客账号及其注册设备。 */
    @Resource
    private UserAccountMapper accounts;
    /** 转正只预检，完善资料时才实际占用名额。 */
    @Resource
    private RegistrationQuota quota;
    /** 与设备自动游客登录共用互斥范围。 */
    @Resource
    private SessionManager sessions;
    /** 转正只验证原登录，不替换登录凭证。 */
    @Resource
    private LoginSessions loginSessions;
    /** 与正式账号注册一起持久化 IM 待办。 */
    @Resource
    private ImAccountService imAccounts;
    /** 等待设备锁时不占用数据库连接。 */
    @Resource
    private PlatformTransactionManager userTransactionManager;

    @Override
    public void upgrade(GuestUpgradeCommand command, BiConsumer<String, String> leaveByLoginSession) {
        LoginMethod method = command.method();
        method.requireProvider();
        // 慢速授权和常见拒绝路径在退房前完成，不持有设备锁或数据库连接。
        var verified = tokens.verify(method, command.identityToken());
        requireAvailable(method, verified.subject());
        quota.requireAvailable(command.client().deviceId(), command.ip());
        // 原设备才是游客登录时查找该用户号的依据，不能直接拿本次请求头选锁。
        var guest = accounts.getByUserId(command.userId());
        requireGuest(guest);
        sessions.withGuestLock(guest.getRegisterDeviceId(), () -> {
            // IM 旧待办的终止状态可能刚刚提交，锁定账号后读取最新记录。
            var transactions = new TransactionTemplate(userTransactionManager);
            transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            transactions.executeWithoutResult(tx -> {
                // 与游客进房、注销和资料更新共用账号行锁，锁内复核等待期间可能发生的变化。
                requireGuest(accounts.lockRelationAccount(command.userId()));
                requireCurrent(command);
                requireAvailable(method, verified.subject());
                leaveByLoginSession.accept(command.userId(), command.loginSessionId());
                register(command, verified);
            });
            return null;
        });
    }

    /** 已封禁用户占用的三方身份同样不能转移，转正入口不能切换账号。 */
    private void requireAvailable(LoginMethod method, String subject) {
        if (identities.getByProvider(method.name(), subject) != null) {
            throw new BizException(ErrorCode.IDENTITY_IN_USE);
        }
    }

    /** 只允许原正常游客转正，迟到的转正请求不能覆盖已生效的账号状态。 */
    private static void requireGuest(UserAccountDO account) {
        if (account == null || AccountStatus.CANCELLED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        if (AccountStatus.BANNED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.BANNED);
        }
        if (!AccountType.GUEST.matches(account.getAccountType()) || !AccountStatus.NORMAL.matches(account.getStatus())) {
            throw new BizException(ErrorCode.CONFLICT);
        }
    }

    /** 退出登录不获取账号行锁，等待期间失效的会话不得继续操作。 */
    private void requireCurrent(GuestUpgradeCommand command) {
        if (command.loginSessionId() == null || !loginSessions.matchesCurrent(command.userId(), command.loginSessionId())) {
            throw new BizException(ErrorCode.SESSION_REVOKED);
        }
    }

    /** 只改注册字段，三方绑定和本地 IM 待办必须一并提交。 */
    private void register(GuestUpgradeCommand command, PlatformIdentityDTO verified) {
        String userId = command.userId();
        if (accounts.upgradeGuest(userId, command.method().name(), command.client().deviceId(), command.ip(), AppClock.now()) != 1) {
            throw new BizException(ErrorCode.CONFLICT);
        }
        try {
            bindings.bind(userId, command.method(), verified.subject(), verified.email());
        } catch (DuplicateKeyException ex) {
            // 不同用户并发抢占同一平台身份时以唯一索引为准，绝不登录抢占成功的账号。
            throw new BizException(ErrorCode.IDENTITY_IN_USE, ErrorCode.IDENTITY_IN_USE.message(), ex);
        }
        // 转正沿用原会话，在绑定成功后按本次三方授权追加记录。
        loginRecords.recordLogin(userId, command.method(), command.client(), command.ip());
        imAccounts.enqueue(userId);
        // 插入可能等候其他事务释放唯一键，若此期间退出登录则回滚全部数据库改动。
        requireCurrent(command);
    }
}
