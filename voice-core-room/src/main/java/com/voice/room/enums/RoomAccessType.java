package com.voice.room.enums;

/**
 * 房间准入方式。
 *
 * @author scx
 */
public enum RoomAccessType {
    /** 公开房。 */
    OPEN,
    /** 密码房。 */
    PASSWORD;

    /**
     * 是否为这个值。
     *
     * @param value 库存的名称
     * @return 相同则为 true
     */
    public boolean matches(String value) {
        return name().equals(value);
    }
}
