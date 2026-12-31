package com.voice.room.service;

import com.voice.room.model.RoomMemberPageView;
import com.voice.room.model.command.RoomSessionCommand;

/**
 * 房间在线成员查询与管理。
 *
 * @author scx
 */
public interface RoomMemberService {
    /** 踢出已确认在本房的目标成员，冷却期间禁止重新进入本房。 */
    void kick(RoomSessionCommand operator, String targetUserId);

    /**
     * 在线成员名单。房主、管理员优先，同组按进房时间。游标分页。
     *
     * @param roomNo 7 位房间号
     * @param cursor 上一页游标。首页为空
     * @param size   本页条数
     * @return 一页
     */
    RoomMemberPageView list(String roomNo, String cursor, Integer size);
}
