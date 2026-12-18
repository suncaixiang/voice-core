package com.voice.room.enums;

/**
 * 上麦方式。
 *
 * @author scx
 */
public enum RoomSeatMode {
    /** 自由上麦。 */
    FREE,
    /** 排麦。 */
    QUEUE;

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
