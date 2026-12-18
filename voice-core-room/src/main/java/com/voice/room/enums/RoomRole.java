package com.voice.room.enums;

/**
 * 房间身份与在线状态相互独立。
 *
 * @author scx
 */
public enum RoomRole {
    /** 房间创建者。 */
    OWNER,
    /** 房主任命的管理员。 */
    ADMIN,
    /** 普通正式账号。 */
    MEMBER,
    /** 游客账号。 */
    GUEST
}
