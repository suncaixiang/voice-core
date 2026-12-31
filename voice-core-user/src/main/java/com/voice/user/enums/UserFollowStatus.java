package com.voice.user.enums;

/**
 * 关注记录的生效状态，不改变关注方向。
 *
 * @author scx
 */
public enum UserFollowStatus {
    /** 参与展示、计数和名额校验。 */
    ACTIVE,
    /** 个人拉黑期间保留原始关注，不占名额。 */
    BLOCKED
}
