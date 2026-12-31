package com.voice.room.error;

import com.voice.common.error.ErrorCode;
import com.voice.common.error.NumericHintException;

import java.util.Map;

/**
 * 告知被踢用户再次进入原房间前需要等待的秒数。
 *
 * @author scx
 */
public final class RoomKickException extends NumericHintException {
    /** 当前冷却剩余秒数，向上取整。 */
    private final int retryAfterSeconds;

    /** 以房间准入脚本读取的实际剩余时间为准。 */
    public RoomKickException(int retryAfterSeconds) {
        super(ErrorCode.ROOM_KICKED);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    /** 只返回等待时间，不公开操作人和累计次数。 */
    @Override
    public Map<String, Integer> hint() {
        return Map.of("retryAfterSeconds", retryAfterSeconds);
    }
}
