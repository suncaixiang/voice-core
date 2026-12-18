package com.voice.room.enums;

/**
 * 排麦批准方式。
 *
 * @author scx
 */
public enum RoomQueueMode {
    /** 手动批准。 */
    MANUAL,
    /** 自动上麦。 */
    AUTO;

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
