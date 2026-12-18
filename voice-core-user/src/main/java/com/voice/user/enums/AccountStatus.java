package com.voice.user.enums;

/**
 * 账号状态。未满 18 岁保持资料未完成，只有用户自己注销才改为已注销。
 *
 * @author scx
 */
public enum AccountStatus {
    /** 资料未完成。未满 18 岁保持这个状态。 */
    INCOMPLETE,
    /** 可正常使用。 */
    NORMAL,
    /** 已封禁。 */
    BANNED,
    /** 已注销。只有用户自己注销才进入这个状态。 */
    CANCELLED;

    public boolean matches(String value) {
        return name().equals(value);
    }
}
