package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserIdentityMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.model.LoginIdentity;
import com.voice.user.enums.LoginMethod;
import com.voice.user.enums.ProfileOutcome;
import com.voice.user.model.LoginAccount;
import com.voice.user.model.command.CompleteProfileCommand;
import com.voice.user.model.command.RegularAccountCommand;
import com.voice.user.service.AccountService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 账号的创建、升级、完善资料和注销。
 *
 * @author scx
 */
@Service
public class AccountServiceImpl implements AccountService {
    /** 注销和关联业务共用同一事务。 */
    @Resource
    private AccountCancellationService cancellation;

    /** 账号创建与初始关系。 */
    @Resource
    private AccountRegistration registration;
    /** 资料写入与状态复核。 */
    @Resource
    private AccountProfileWriter profiles;

    @Resource
    private UserAccountMapper accounts;
    @Resource
    private UserIdentityMapper identities;

    /** 第三方绑定和平台邮箱。 */
    @Resource
    private AccountIdentitySupport identityBindings;

    /**
     * 按内部主键查询账号。
     *
     * @param id 数据库自增主键
     * @return 账号，不存在时为空
     */
    @Override
    public UserAccountDO get(long id) {
        return accounts.selectById(id);
    }

    /**
     * 按 8 位用户号查询账号。
     *
     * @param userId 对外的 8 位用户号
     * @return 账号，没有时为空
     */
    @Override
    public UserAccountDO getByUserId(String userId) {
        // 空号不查库，避免把空白当成一个用户号去匹配。
        if (userId == null || userId.isBlank()) {
            return null;
        }
        return accounts.getByUserId(userId.strip());
    }

    /**
     * 登录签发新会话成功后写最近登录时间。刷新和心跳不写。
     *
     * @param userId 8 位用户号
     */
    @Override
    public void markLastLoginAt(String userId) {
        // 签发凭证期间可能刚完成注销。相同时间写入也可能影响零行，需核对实际状态。
        if (accounts.updateLastLoginAt(userId, AppClock.now()) == 0) {
            var current = accounts.getByUserId(userId);
            if (current == null || AccountStatus.CANCELLED.matches(current.getStatus())) {
                throw new BizException(ErrorCode.UNAUTHORIZED);
            }
        }
    }

    /**
     * 查询这台设备上仍可使用的游客。已注销或已升级的账号不算。
     *
     * @param deviceId 设备号
     * @return 正常状态的游客，没有时为空
     */
    @Override
    public UserAccountDO getActiveGuest(String deviceId) {
        return accounts.getActiveGuest(deviceId);
    }

    /**
     * 按登录平台和平台用户号查询绑定。
     *
     * @param provider 登录方式
     * @param subject 平台侧用户号
     * @return 绑定记录，没有时为空
     */
    @Override
    public LoginIdentity getIdentity(LoginMethod provider, String subject) {
        return identities.getByProvider(provider.name(), subject);
    }

    /**
     * 令牌里这次有邮箱才写。Apple 后续登录常常不再带邮箱，已有值要留着。
     */
    @Override
    public void rememberProviderEmail(long identityId, String email) {
        identityBindings.rememberEmail(identityId, email);
    }

    /**
     * 创建游客。同一设备已有正常游客时直接返回原账号，不重新分配 8 位用户 ID。
     *
     * @param deviceId 设备号
     * @param ip 客户端 IP
     * @return 游客账号
     */
    @Override
    @Transactional
    public UserAccountDO saveGuest(String deviceId, String ip) {
        return registration.saveGuest(deviceId, ip);
    }

    /**
     * 用第三方身份新建普通用户。资料未完成，创建时只预检名额。
     *
     * @param command 登录方式、平台用户号、昵称、设备号和 IP
     * @return 首次登录必须复核的绑定编号和用户号
     */
    @Override
    @Transactional
    public LoginIdentity saveRegular(RegularAccountCommand command) {
        return registration.saveRegular(command);
    }

    /**
     * 只在已公开头像为空时写入。用户后来提交的头像不会被三方头像盖掉。
     */
    @Override
    public void publishAvatar(UserAccountDO account, String objectKey) {
        // 没有账号或没有可写的对象键时，不拿三方头像覆盖。
        if (account == null || account.getId() == null || objectKey == null || objectKey.isBlank()) {
            return;
        }
        // 用户已经有公开头像时，后来的三方头像不能盖掉。
        if (account.getAvatarKey() != null && !account.getAvatarKey().isBlank()) {
            return;
        }
        String key = objectKey.strip();
        // 没有配置默认头像时，审核中的空值或人工拒绝留下的空值也不能被登录补图覆盖。
        int updated = accounts.fillPlatformAvatar(account.getId(), key);
        // 条件更新没抢到说明并发已经写上了头像，内存对象保持原样。
        if (updated > 0) {
            account.setAvatarKey(key);
        }
    }

    /** 成年后才会占用名额，获取分布式锁前不能开启写事务。 */
    @Override
    public ProfileOutcome complete(String userId, CompleteProfileCommand command) {
        return profiles.complete(userId, command);
    }

    /** 仅变更国家或图片时需要读取当前值，普通资料直接条件更新。 */
    @Override
    @Transactional
    public String updateProfile(String userId, CompleteProfileCommand command) {
        return profiles.updateProfile(userId, command);
    }

    /** 由注销服务负责锁定账号、关联业务和冲突重试。 */
    @Override
    public void cancel(String userId, AccountType expectedType) {
        cancellation.cancel(userId, expectedType);
    }

    @Override
    public LoginAccount loginAccount(String userId) {
        return accounts.loginAccount(userId);
    }

    @Override
    public String loginStatus(String userId) {
        return accounts.loginStatus(userId);
    }
}
