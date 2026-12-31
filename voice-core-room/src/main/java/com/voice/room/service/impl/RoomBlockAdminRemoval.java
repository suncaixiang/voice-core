package com.voice.room.service.impl;

import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomOperationType;
import com.voice.room.enums.RoomRole;
import jakarta.annotation.Resource;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 个人拉黑和房间拉黑共用的管理员撤权，在房间锁内执行。
 *
 * @author scx
 */
@Service
class RoomBlockAdminRemoval {
    /** 管理员授权。 */
    @Resource
    private RoomAdminMapper admins;
    /** 角色缓存。 */
    @Resource
    private RoomRoleCache roleCache;
    /** 操作日志。 */
    @Resource
    private RoomOperationLogService history;
    /** 角色变动通知。 */
    @Resource
    private RoomEventPublisher publisher;

    /** 只有房主可以拉黑管理员。撤权与拉黑必须一起提交。 */
    void revoke(RoomInfoDO row, String actor, String user) {
        String room = row.getRoomNo();
        if (!admins.isAdmin(room, user)) {
            return;
        }
        RoomAccessPolicy.requireOwner(row, actor);
        admins.remove(room, user);
        roleCache.invalidateAdmins(room);
        history.record(row, actor, RoomOperationType.REMOVE_ADMIN, Map.of("userId", user), null);
        publisher.roleChanged(room, user, RoomRole.MEMBER);
    }
}
