package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.config.service.SensitiveWordService;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserStatisticsMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.LoginMethod;
import com.voice.user.model.LoginIdentity;
import com.voice.user.im.service.ImAccountService;
import com.voice.user.model.command.RegularAccountCommand;
import com.voice.user.util.GuestNames;
import com.voice.user.util.Nicknames;
import com.voice.user.util.OrdinaryUserIds;
import org.springframework.stereotype.Component;

/**
 * 分配业务用户号，仅为正式账号绑定身份并登记 IM 待办。
 *
 * @author scx
 */
@Component
class AccountRegistration {
    /** 普通用户号生成冲突时最多尝试次数。 */
    private static final int ID_ATTEMPTS = 20;
    /** 账号创建与用户号查重。 */
    private final UserAccountMapper accounts;
    /** 初始关注统计。 */
    private final UserStatisticsMapper statistics;
    /** 正式账号名额预检。 */
    private final RegistrationQuota quota;
    /** 第三方身份绑定。 */
    private final AccountIdentitySupport identityBindings;
    /** 昵称过滤。 */
    private final SensitiveWordService sensitiveWords;
    /** 提交后唤醒 IM 注册。 */
    private final ImAccountService imAccounts;

    /** 创建账号时同步初始化统计、登录身份和 IM 待办。 */
    AccountRegistration(UserAccountMapper accounts,
                        UserStatisticsMapper statistics,
                        RegistrationQuota quota,
                        AccountIdentitySupport identityBindings,
                        SensitiveWordService sensitiveWords,
                        ImAccountService imAccounts) {
        this.accounts = accounts;
        this.statistics = statistics;
        this.quota = quota;
        this.identityBindings = identityBindings;
        this.sensitiveWords = sensitiveWords;
        this.imAccounts = imAccounts;
    }

    /**
     * 创建游客。同一设备已有正常游客时直接返回原账号，不重新分配 8 位用户 ID。
     *
     * @param deviceId 设备号
     * @param ip 客户端 IP
     * @return 游客账号
     */
    UserAccountDO saveGuest(String deviceId, String ip) {
        // 重复游客登录复用原账号。并发创建由登录侧的设备锁挡住。
        UserAccountDO existing = accounts.getActiveGuest(deviceId);
        if (existing != null) {
            return existing;
        }
        UserAccountDO account = base(deviceId, ip);
        account.setAccountType(AccountType.GUEST.name());
        account.setStatus(AccountStatus.NORMAL.name());
        account.setLoginMethod(LoginMethod.GUEST.name());
        // 游客昵称是 Guest 加 4 或 5 个英文字母，不进资料页，也不占注册名额。
        account.setNickname(GuestNames.next());
        accounts.insert(account);
        // 关注统计从 0 开始。没有这一行时关注会再插入。
        statistics.insertIgnore(account.getUserId(), AppClock.now());
        return account;
    }

    /**
     * 用第三方身份新建普通用户。资料未完成，创建时只预检名额。
     *
     * @param command 登录方式、平台用户号、昵称、设备号和 IP
     * @return 首次登录绑定
     */
    LoginIdentity saveRegular(RegularAccountCommand command) {
        // 正式注册先预检名额。游客、资料未完成、已注销都不计入。
        quota.requireAvailable(command.getDeviceId(), command.getIp());
        UserAccountDO account = base(command.getDeviceId(), command.getIp());
        account.setAccountType(AccountType.REGULAR.name());
        account.setStatus(AccountStatus.INCOMPLETE.name());
        account.setLoginMethod(command.getProvider().name());
        // 先按平台原文判断长度，通过后再替换屏蔽词。
        account.setNickname(maskNickname(Nicknames.optional(command.getNickname())));
        // 三方头像已经转成对象键。没有时留空，等用户以后自己提交。
        if (command.getAvatarKey() != null && !command.getAvatarKey().isBlank()) {
            account.setAvatarKey(command.getAvatarKey().strip());
        }
        // 国家等用户自己保存。登录只按 IP 返回预填，不写进账号。
        accounts.insert(account);
        // 关注统计从 0 开始。没有这一行时关注会再插入。
        statistics.insertIgnore(account.getUserId(), AppClock.now());
        var identity = identityBindings.bind(account.getUserId(), command.getProvider(), command.getSubject(), command.getEmail());
        imAccounts.enqueue(account.getUserId());
        return identity;
    }

    /**
     * 填 8 位用户 ID、注册设备和注册 IP。内部主键由数据库自增，账号类型由调用方再写。
     */
    private UserAccountDO base(String deviceId, String ip) {
        UserAccountDO account = new UserAccountDO();
        account.setUserId(allocateUserId());
        account.setRegisterDeviceId(deviceId);
        account.setRegisterIp(ip);
        account.setRegisteredAt(AppClock.now());
        return account;
    }

    /**
     * 分配普通 8 位用户 ID。跳过保留号段、保留前缀和靓号形态。用尽重试次数就让客户端稍后再试。
     */
    private String allocateUserId() {
        for (int i = 0; i < ID_ATTEMPTS; i++) {
            String userId = OrdinaryUserIds.random();
            // 随机号可能撞上靓号或已经分配的号，两种都不能用。
            if (OrdinaryUserIds.ordinary(userId) && accounts.countByUserId(userId) == 0) {
                return userId;
            }
        }
        throw new BizException(ErrorCode.BUSY);
    }

    /**
     * 昵称长度已经按原文判断。这里只替换完整的屏蔽词。
     */
    private String maskNickname(String nickname) {
        // 可选昵称没通过长度时是空，这里不再替换，避免把 null 送进屏蔽词。
        if (nickname == null) {
            return null;
        }
        return sensitiveWords.mask(nickname);
    }
}
