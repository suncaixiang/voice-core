package com.voice.room.service.impl;

import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.enums.RoomEventType;
import com.voice.user.enums.UserBlacklistAction;
import com.voice.user.model.UserBlacklistChangedEvent;
import jakarta.annotation.Resource;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 只将房主主动发起的个人拉黑应用到该房主的有效房间。
 *
 * @author scx
 */
@Service
public class RoomUserBlacklistListener {
    /** 按主键有序锁房间。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 房间准入集合。 */
    @Resource
    private RoomBlacklistStore cache;
    /** 管理员撤权。 */
    @Resource
    private RoomBlockAdminRemoval admins;
    /** 包括待确认会话的用户索引。 */
    @Resource
    private RoomSnapshots snapshots;
    /** 事务内登记强制退房。 */
    @Resource
    private RoomRemovalService removals;

    /** 双方互拉也要独立处理每位房主的房间，不写入房间黑名单。 */
    @EventListener
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.MANDATORY)
    public void changed(UserBlacklistChangedEvent event) {
        String target = event.targetUserId();
        for (var room : rooms.activeByOwner(event.userId())) {
            String number = room.getRoomNo();
            // 持锁失效后，新的 join 和 confirm 要等待已提交名单回填。
            cache.invalidate(number);
            if (event.action() == UserBlacklistAction.REMOVE) {
                removals.finishPending(number, target);
                continue;
            }
            admins.revoke(room, event.userId(), target);
            String sid = snapshots.sessionInRoom(number, target);
            if (sid != null) {
                removals.enqueue(number, target, sid, RoomEventType.ROOM_FORCED_LEAVE);
            }
        }
    }
}
