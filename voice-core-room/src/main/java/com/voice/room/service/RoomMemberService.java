package com.voice.room.service;

import com.voice.room.model.RoomMemberPageView;
import com.voice.room.model.RoomSessionView;
import com.voice.room.model.command.RoomSessionCommand;

/**
 * 房间在线会话、名单和管理员关系。在房状态在 Redis，管理员关系在库。
 *
 * @author scx
 */
public interface RoomMemberService {

    /**
     * 申请进房或续签听众凭证。连接声网成功后再确认。
     */
    default RoomSessionView join(RoomSessionCommand command, String requestId) {
        return join(command, requestId, null);
    }

    /** 仅首次申请携带密码，续签仍使用原会话。 */
    RoomSessionView join(RoomSessionCommand command, String requestId, String password);

    /** 当前房主或管理员设置、替换密码。 */
    void setPassword(RoomSessionCommand operator, String password);

    /** 当前房主或管理员恢复公开准入。 */
    void removePassword(RoomSessionCommand operator);

    /**
     * 确认当前会话并计入在线人数。
     */
    RoomSessionView confirm(RoomSessionCommand command);

    /**
     * 退出指定会话。重复退出无副作用。
     */
    void leave(RoomSessionCommand command);

    /**
     * 查询当前登录会话已确认的房间。没有则为空。
     */
    RoomSessionView current(RoomSessionCommand command);

    /** 校验登录、房间会话、心跳和在线成员，返回服务端当前身份。 */
    RoomSessionView requireSession(RoomSessionCommand command);

    /**
     * 在线成员名单。房主、管理员优先，同组按进房时间。游标分页。
     *
     * @param roomNo 7 位房间号
     * @param cursor 上一页游标。首页为空
     * @param size   本页条数
     * @return 一页
     */
    RoomMemberPageView list(String roomNo, String cursor, Integer size);

    /**
     * 房间全部管理员，包含离线账号。
     *
     * @param roomNo 7 位房间号
     * @return 管理员名单
     */
    RoomMemberPageView admins(String roomNo);

    /**
     * 房主添加在线正式账号为管理员。
     */
    void addAdmin(RoomSessionCommand operator, String targetUserId);

    /**
     * 房主取消管理员。目标离线仍可取消。
     */
    void removeAdmin(RoomSessionCommand operator, String targetUserId);

    /**
     * 解散时清理管理员及在线会话。
     */
    void close(String roomNo);

    /**
     * 按心跳截止时间清理超时会话。
     */
    void cleanup();

    /**
     * 重试仍有效的声网撤权任务。
     */
    void revokeExpired();
}
