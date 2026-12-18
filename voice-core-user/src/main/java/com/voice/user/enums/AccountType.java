package com.voice.user.enums;

/**
 * 账号类型。游客和普通用户在创建时就会确定。
 *
 * @author scx
 */
public enum AccountType {
    /** 游客。创建时确定，升级后不再是游客。 */
    GUEST,
    /** 普通用户。 */
    REGULAR;

    public boolean matches(String value) {
        return name().equals(value);
    }
}
