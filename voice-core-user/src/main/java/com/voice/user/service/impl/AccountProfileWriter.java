package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.config.service.CountryService;
import com.voice.config.service.SensitiveWordService;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.Gender;
import com.voice.user.enums.ProfileOutcome;
import com.voice.user.model.command.CompleteProfileCommand;
import com.voice.user.util.Ages;
import com.voice.user.util.Introductions;
import com.voice.user.util.Nicknames;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 保存完善资料和普通编辑，协调年龄、名额及受审核保护的图片字段。
 *
 * @author scx
 */
@Component
class AccountProfileWriter {
    /** 资料条件更新及账号行锁。 */
    private final UserAccountMapper accounts;
    /** 注册名额与完成状态。 */
    private final RegistrationQuota quota;
    /** 昵称与简介过滤。 */
    private final SensitiveWordService sensitiveWords;
    /** 启用国家。 */
    private final CountryService countryCatalog;
    /** 头像和背景审核写入。 */
    private final ProfileImageWriter images;
    /** 未成年资料的独立写入边界。 */
    private final PlatformTransactionManager userTransactionManager;

    /** 绑定资料校验、名额复核、图片变更和用户库事务。 */
    AccountProfileWriter(UserAccountMapper accounts,
                         RegistrationQuota quota,
                         SensitiveWordService sensitiveWords,
                         CountryService countryCatalog,
                         ProfileImageWriter images,
                         @Qualifier("userTransactionManager") PlatformTransactionManager userTransactionManager) {
        this.accounts = accounts;
        this.quota = quota;
        this.sensitiveWords = sensitiveWords;
        this.countryCatalog = countryCatalog;
        this.images = images;
        this.userTransactionManager = userTransactionManager;
    }

    /** 成年后才会占用名额，获取分布式锁前不能开启写事务。 */
    ProfileOutcome complete(String userId, CompleteProfileCommand command) {
        CompleteProfileCommand profile = prepare(command);
        if (!Ages.adult(profile.birthDate(), AppClock.today())) {
            // 未成年仍可保存资料并修改生日，无需与其他账号争用名额。
            return new TransactionTemplate(userTransactionManager).execute(tx -> {
                UserAccountDO account = RegistrationQuota.requireIncomplete(accounts.lockProfile(userId));
                saveProfile(userId, profile, account);
                return ProfileOutcome.UNDERAGE;
            });
        }
        return quota.complete(userId, account -> saveProfile(userId, profile, account));
    }

    /** 仅变更国家或图片时需要读取当前值，普通资料直接条件更新。 */
    String updateProfile(String userId, CompleteProfileCommand command) {
        CompleteProfileCommand profile = prepare(command);
        if (!Ages.adult(profile.birthDate(), AppClock.today())) {
            throw new BizException(ErrorCode.UNDERAGE);
        }
        UserAccountDO current = null;
        if (profile.countryCode() != null || profile.avatarKey() != null || profile.backgroundKey() != null) {
            current = requireEditable(accounts.lockProfile(userId));
        }
        saveProfile(userId, profile, current);
        // 房间同步仍处于外层事务内，只返回确实改变的国家代码。
        String country = profile.countryCode();
        return country != null && !country.equals(current.getCountryCode()) ? country : null;
    }

    /** 规范化输入时保留未提交与主动清空的区别。 */
    private CompleteProfileCommand prepare(CompleteProfileCommand command) {
        return new CompleteProfileCommand(maskNickname(Nicknames.require(command.nickname())),
                introduction(command.introduction()), command.avatarKey(), command.backgroundKey(),
                gender(command.gender()), command.birthDate(), country(command.countryCode()));
    }

    /** 独立更新资料列，换图申请和图片公开键与本次写入同事务。 */
    private void saveProfile(String userId, CompleteProfileCommand profile, UserAccountDO current) {
        if (accounts.updateProfile(userId, profile) == 0) {
            // 驱动可能只报告实际变更行数。同值保存仍要处理图片申请。
            requireEditable(accounts.lockProfile(userId));
        }
        if (profile.avatarKey() != null || profile.backgroundKey() != null) {
            current.setGender(profile.gender());
            images.applyImages(current, profile);
        }
    }

    /** 登录后到写入前账号可能已失效。 */
    private static UserAccountDO requireEditable(UserAccountDO account) {
        if (account == null || AccountStatus.CANCELLED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        if (AccountStatus.BANNED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.BANNED);
        }
        return account;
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

    /**
     * 简介可选。不传则保留，传空串则清掉。先按原文限制长度，再替换屏蔽词。
     */
    private String introduction(String requested) {
        // 不传简介表示这次不改，保留库里的原文。
        if (requested == null) {
            return null;
        }
        String introduction = Introductions.limit(requested);
        // 传了空串是清掉。空白不能再去做屏蔽词替换。
        if (introduction == null) {
            return "";
        }
        return sensitiveWords.mask(introduction);
    }

    /**
     * 性别必填，只接受男、女、不愿透露，没有默认值。
     */
    private static String gender(String gender) {
        // 性别没有默认值，不传不能落成某个枚举。
        if (gender == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择性别");
        }
        try {
            return Gender.valueOf(gender.strip().toUpperCase()).name();
        } catch (IllegalArgumentException ex) {
            // 男、女、不愿透露以外的值都拒绝，避免把脏字符串写进账号。
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择性别", ex);
        }
    }

    /**
     * 国家选填。用户没填时保留原来的值，填了就必须是启用的二位代码。
     */
    private String country(String requested) {
        // 国家选填。没填就保留原来的值，不能把空串写进国家码。
        if (requested == null || requested.isBlank()) {
            return null;
        }
        String value = requested.strip().toUpperCase();
        // 停用或不存在的国家码不能保存，否则资料页对不上国家列表。
        if (!countryCatalog.enabled(value)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "国家代码不正确");
        }
        return value;
    }
}
