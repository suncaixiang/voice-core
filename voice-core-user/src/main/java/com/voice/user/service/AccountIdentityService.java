package com.voice.user.service;

import com.voice.user.enums.LoginMethod;
import com.voice.user.model.IdentityBinding;

import java.util.List;

/**
 * 正式账号管理本人的第三方登录身份。
 *
 * @author scx
 */
public interface AccountIdentityService {
    /** 按设置页顺序返回所有支持的平台。 */
    List<IdentityBinding> list(String userId);

    /** 只关联校验通过且尚未被占用的身份，不执行登录或注册。 */
    void bind(String userId, String sessionId, LoginMethod method, String identityToken);

    /** 只解除指定平台，保留当前会话和至少一个登录方式。 */
    void unbind(String userId, String sessionId, LoginMethod method);
}
