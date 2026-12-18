package com.voice.room.enums;

/**
 * 房间支持的麦位数量，接口和数据库均使用对应的整数。
 *
 * @author scx
 */
public enum RoomSeatCount {
    /** 双麦位。 */
    TWO(2),
    /** 六麦位。 */
    SIX(6),
    /** 十二麦位。 */
    TWELVE(12),
    /** 二十四麦位。 */
    TWENTY_FOUR(24);

    /** 房间麦位数。 */
    private final int count;

    RoomSeatCount(int count) {
        this.count = count;
    }

    /** 判断运营配置是否对应一种可用的麦位数量。 */
    public static boolean supports(Integer count) {
        if (count == null) {
            return false;
        }
        for (RoomSeatCount seats : values()) {
            if (seats.count == count) {
                return true;
            }
        }
        return false;
    }
}
