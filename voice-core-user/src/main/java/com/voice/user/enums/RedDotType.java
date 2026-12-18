package com.voice.user.enums;

/**
 * 个人中心三类名单的红点。
 *
 * @author scx
 */
public enum RedDotType {
    /** 我关注的人有变化。 */
    FOLLOWING,
    /** 粉丝有变化。 */
    FOLLOWER,
    /** 好友有变化。 */
    FRIEND;

    /**
     * 是否等于接口里的 type。
     */
    public boolean matches(String value) {
        return name().equals(value);
    }

    /**
     * 按接口字符串取值。不认识时为空。
     */
    public static RedDotType of(String value) {
        // 空 type 当不认识，调用方再决定是否拒绝。
        if (value == null || value.isBlank()) {
            return null;
        }
        for (RedDotType type : values()) {
            // 去掉首尾空白再比，避免客户端多打空格就对不上。
            if (type.matches(value.strip())) {
                return type;
            }
        }
        return null;
    }
}
