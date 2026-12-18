package com.voice.user.enums;

/**
 * 动态或评论的删除人类型。
 *
 * @author scx
 */
public enum MomentDeletedByType {
    /** 作者在 App 自删动态，或评论本人、动态作者在 App 删评。 */
    ACCOUNT,
    /** 运营后台删除。 */
    ADMIN;

    /**
     * 是否为这个类型。
     *
     * @param value 库存的类型名
     * @return 相同则为 true
     */
    public boolean matches(String value) {
        return name().equals(value);
    }
}
