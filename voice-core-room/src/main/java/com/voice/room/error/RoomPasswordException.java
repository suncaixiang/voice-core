package com.voice.room.error;

import com.voice.common.error.ErrorCode;
import com.voice.common.error.NumericHintException;

import java.util.Map;

/**
 * 房间密码错误的公开重试提示，只携带剩余次数或剩余秒数。
 *
 * @author scx
 */
public final class RoomPasswordException extends NumericHintException {
    /** 客户端提示数字。 */
    private final int value;

    /** 只允许脚本返回的两类重试提示。 */
    private RoomPasswordException(ErrorCode code, int value) {
        super(code);
        this.value = value;
    }

    /** 尚可继续输入的次数。 */
    public static RoomPasswordException incorrect(int attempts) {
        return new RoomPasswordException(ErrorCode.ROOM_PASSWORD_INCORRECT, attempts);
    }

    /** 距解锁的实际秒数。 */
    public static RoomPasswordException locked(int seconds) {
        return new RoomPasswordException(ErrorCode.ROOM_PASSWORD_LOCKED, seconds);
    }

    /** 只向客户端返回当前错误对应的提示字段。 */
    @Override
    public Map<String, Integer> hint() {
        return errorCode() == ErrorCode.ROOM_PASSWORD_LOCKED
                ? Map.of("retryAfterSeconds", value) : Map.of("remainingAttempts", value);
    }
}
