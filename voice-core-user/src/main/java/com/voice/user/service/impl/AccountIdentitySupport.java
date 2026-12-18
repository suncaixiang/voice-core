package com.voice.user.service.impl;

import com.voice.common.text.Texts;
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
    /** 平台绑定。 */
    @Resource
    private UserIdentityMapper identities;

    /**
     * 写入一条绑定。一个账号同一时间只保留一条。
     *
     * @param userId 8 位用户号
     * @param provider  登录方式
     * @param subject   平台用户号
     * @param email     平台邮箱，可空
     */
    void bind(String userId, String provider, String subject, String email) {
        UserIdentityDO identity = new UserIdentityDO();
        identity.setUserId(userId);
        identity.setProvider(provider);
        identity.setProviderSubject(subject);
        identity.setEmail(Texts.clean(email));
        identities.insert(identity);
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
