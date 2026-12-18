package com.voice.room.enums;

/**
 * 房间生命状态。与准入方式 access_type 不是同一列。
 *
 * @author scx
 */
public enum RoomStatus {
    /** 未解散，可出现在客户端列表。 */
    ACTIVE,
    /** 已解散。行保留，阻止客户端再创建。 */
    DISSOLVED;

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
