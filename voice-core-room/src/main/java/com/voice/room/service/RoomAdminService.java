package com.voice.room.service;

import com.voice.room.model.RoomMemberPageView;
import com.voice.room.model.command.RoomSessionCommand;

/**
 * 管理员名单和任命、撤销。
 *
 * @author scx
 */
public interface RoomAdminService {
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
}
