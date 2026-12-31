package com.voice.user.enums;

/**
 * 一条有方向的个人黑名单变动。
 *
 * @author scx
 */
public enum UserBlacklistAction {
    /** 本人主动拉黑目标。 */
    ADD,
    /** 本人解除目标。 */
    REMOVE
}
