package com.voice.room.service;

import com.voice.room.model.RoomSessionView;
import com.voice.room.model.command.RoomSessionCommand;

/**
 * 申请、确认、续签和退出房间会话。
 *
 * @author scx
 */
public interface RoomSessionService {
    /** 长连接路由恢复发现准入缓存缺失时，触发按房间回填。 */
    void warmAdmission(String roomNo);

    /** 仅续期指定房间内当前登录已确认的会话，路由失效时返回 false。 */
    boolean heartbeat(String roomNo, String userId, String loginSessionId);

    /**
     * 申请进房或续签听众凭证。连接声网成功后再确认。
     */
    default RoomSessionView join(RoomSessionCommand command, String requestId) {
        return join(command, requestId, null);
    }

    /** 仅首次申请携带密码，续签仍使用原会话。 */
    RoomSessionView join(RoomSessionCommand command, String requestId, String password);

    /**
     * 确认当前会话并计入在线人数。
     */
    RoomSessionView confirm(RoomSessionCommand command);

    /**
     * 退出指定会话。重复退出无副作用。
     */
    void leave(RoomSessionCommand command);

    /** 按用户号和登录编号同步退房，覆盖待确认申请。无房间时直接完成，清理失败抛出异常。 */
    void leaveByLoginSession(String userId, String loginSessionId);

    /**
     * 查询当前登录会话已确认的房间。没有则为空。
     */
    RoomSessionView current(RoomSessionCommand command);

    /** 校验登录、房间会话、心跳和在线成员，返回服务端当前身份。 */
    RoomSessionView requireSession(RoomSessionCommand command);
}
