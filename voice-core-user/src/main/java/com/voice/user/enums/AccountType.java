package com.voice.user.enums;

/**
 * 账号类型。游客完成第三方授权后可保留用户号转为正式账号。
 *
 * @author scx
 */
public enum AccountType {
    /** 游客账号。 */
    GUEST,
    /** 普通用户。 */
    REGULAR;

    public boolean matches(String value) {
        return name().equals(value);
    }
}
