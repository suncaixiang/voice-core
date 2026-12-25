package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.Texts;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.LoginMethod;
import com.voice.user.model.LoginIdentity;
import com.voice.user.dao.UserIdentityMapper;
import com.voice.user.dataobject.UserIdentityDO;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

/**
 * 第三方绑定的写入。邮箱只存在绑定上，不回给客户端。
 *
 * @author scx
 */
@Component
class AccountIdentitySupport {
    /** 签发和解绑按同一账号串行，与注销的锁顺序一致。 */
    @Resource
    private UserAccountMapper accounts;
    /** 平台绑定。 */
    @Resource
    private UserIdentityMapper identities;

    /** 等待账号行锁期间可能已被封禁或注销，资料未完善的正式账号仍能登录。 */
    void lockRegular(String userId) {
        var account = accounts.lockRelationAccount(userId);
        if (account == null || AccountStatus.CANCELLED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        if (AccountStatus.BANNED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.BANNED);
        }
        if (!AccountType.REGULAR.matches(account.getAccountType())) {
            throw new BizException(ErrorCode.GUEST_RESTRICTED);
        }
    }

    /**
     * 注册和新增平台共用的插入操作，唯一键冲突不能覆盖原账号。
     *
     * @param userId 8 位用户号
     * @param provider  登录方式
     * @param subject   平台用户号
     * @param email     平台邮箱，可空
     */
    LoginIdentity bind(String userId, LoginMethod provider, String subject, String email) {
        UserIdentityDO identity = new UserIdentityDO();
        identity.setUserId(userId);
        identity.setProvider(provider.name());
        identity.setProviderSubject(subject);
        identity.setEmail(Texts.clean(email));
        identities.insert(identity);
        // 首次注册后也要以真正插入的主键核对登录，不能借用解绑后重建的新记录。
        return new LoginIdentity(identity.getId(), userId);
    }

    /**
     * 这次登录拿到邮箱才覆盖。空值不改已有邮箱。
     *
     * @param identityId 绑定主键
     * @param email      平台邮箱
     */
    void rememberEmail(long identityId, String email) {
        String value = Texts.clean(email);
        // 这次没拿到邮箱就保留已有的，不能用空值把库里的邮箱清掉。
        if (value == null) {
            return;
        }
        identities.updateEmail(identityId, value);
    }
}
