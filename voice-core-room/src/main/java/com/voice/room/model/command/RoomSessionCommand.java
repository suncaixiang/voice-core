package com.voice.room.model.command;

/**
 * 当前登录用户发起的房间会话操作。登录会话取自服务端上下文。
 *
 * @author scx
 */
public record RoomSessionCommand(
        /** 7 位房间号。查当前房间时可空。 */
        String roomNo,
        /** 8 位用户号。 */
        String userId,
        /** 登录会话编号。 */
        String loginSessionId,
        /** 房间会话编号。申请进房时由服务端生成。 */
        String sessionId,
        /** 账号类型。 */
        String accountType,
        /** 账号状态。 */
        String status
) {
    /**
     * 避免日志记下会话编号。
     */
    @Override
    public String toString() {
        return "RoomSessionCommand[roomNo=" + roomNo + "]";
    }
}
