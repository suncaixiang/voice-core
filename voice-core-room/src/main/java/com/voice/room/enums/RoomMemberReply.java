package com.voice.room.enums;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.error.RoomKickException;
import com.voice.room.error.RoomPasswordException;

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

    /** 固定拒绝码，带剩余次数或时间的结果单独解析。 */
    private static final java.util.Map<String, ErrorCode> REFUSALS = java.util.Map.of(
            "target-unavailable", ErrorCode.TARGET_USER_UNAVAILABLE,
            "blacklisted", ErrorCode.ROOM_BLACKLISTED, DENIED.code, ErrorCode.ROOM_PERMISSION_DENIED,
            CLOSED.code, ErrorCode.NOT_FOUND);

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
        // 空结果或缓存未就绪时，均不允许继续入房。
        if (result == null || BUSY.matches(result)) {
            throw new BizException(ErrorCode.BUSY);
        }
        ErrorCode failure = REFUSALS.get(result);
        if (failure != null) {
            throw new BizException(failure);
        }
        // 被踢后的禁入独立于房间密码，管理员免密也需等待冷却。
        if (result.startsWith("kicked:")) {
            throw new RoomKickException(Integer.parseInt(result.substring("kicked:".length())));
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
