package com.voice.user.model;

import com.voice.user.enums.LoginMethod;

/**
 * 本人可见的第三方登录方式及解绑资格，不包含平台身份和邮箱。
 *
 * @author scx
 */
public record IdentityBinding(
        /** 展示平台。 */
        LoginMethod method,
        /** 当前用户是否已关联该平台。 */
        boolean bound,
        /** 解绑后仍至少保留一种登录方式。 */
        boolean canUnbind) {
}
