package com.voice.user.enums;

/**
 * 登录方式。只有 Facebook、Google、Apple 和游客。
 *
 * @author scx
 */
public enum LoginMethod {
    /** Facebook 登录。 */
    FACEBOOK,
    /** Google 登录。 */
    GOOGLE,
    /** Apple 登录。 */
    APPLE,
    /** 游客登录。不使用平台身份令牌。 */
    GUEST
}
