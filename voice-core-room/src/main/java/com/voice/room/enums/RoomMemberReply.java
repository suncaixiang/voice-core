package com.voice.room.enums;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.error.RoomPasswordException;

/**
 * 房间成员 Redis 脚本的固定返回码。由各房间脚本共用。
 *
 * @author scx
 */
public enum RoomMemberReply {
    /** 会话对不上或未确认。 */
    INVALID("invalid"),
    /** 房间准入方式不允许当前操作。 */
    DENIED("denied"),
    /** 房间已解散。 */
    CLOSED("closed"),
    /** 管理员缓存未就绪。 */
    BUSY("busy"),
    /** 无业务数据的成功。 */
    OK("ok");

    /** 脚本返回的原文。 */
    private final String code;

    RoomMemberReply(String code) {
        this.code = code;
    }

    /**
     * 是否等于这段脚本返回值。
     */
    public boolean matches(String value) {
        return code.equals(value);
    }

    /** 将脚本协议的准入、关闭和缓存缺失映射到稳定业务码。 */
    public static String checked(String result) {
        if (DENIED.matches(result)) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
        if (CLOSED.matches(result)) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        // busy 表示管理员缓存还没回填完，客户端可重试。
        if (BUSY.matches(result) || result == null) {
            throw new BizException(ErrorCode.BUSY);
        }
        return checkPasswordResult(result);
    }

    /** 先解析准入错误，再由调用方按成功协议反序列化会话。 */
    private static String checkPasswordResult(String result) {
        if ("password-required".equals(result)) {
            throw new BizException(ErrorCode.ROOM_PASSWORD_REQUIRED);
        }
        if (result.startsWith("incorrect:")) {
            throw RoomPasswordException.incorrect(Integer.parseInt(result.substring("incorrect:".length())));
        }
        if (result.startsWith("locked:")) {
            throw RoomPasswordException.locked(Integer.parseInt(result.substring("locked:".length())));
        }
        return result;
    }
}
