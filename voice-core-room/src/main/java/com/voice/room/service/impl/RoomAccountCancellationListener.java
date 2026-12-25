package com.voice.room.service.impl;

import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.dao.RoomDissolveRequestMapper;
import com.voice.room.dao.RoomFollowMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.enums.RoomDissolveReviewStatus;
import com.voice.room.enums.RoomOperationType;
import com.voice.room.enums.RoomRole;
import com.voice.room.enums.RoomStatus;
import com.voice.room.service.RoomLifecycleService;
import com.voice.user.model.AccountCancelledEvent;
import java.util.Map;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 账号注销的房间清理，和账号、关注关系在同一业务库事务内提交。
 *
 * @author scx
 */
@Service
public class RoomAccountCancellationListener {
    /** 房间状态和行锁。 */
    private final RoomInfoMapper rooms;
    /** 解散申请。 */
    private final RoomDissolveRequestMapper requests;
    /** 管理员授权。 */
    private final RoomAdminMapper admins;
    /** 房间关注。 */
    private final RoomFollowMapper follows;
    /** 房间正式解散和提交后的关闭补偿。 */
    private final RoomLifecycleService lifecycle;
    /** 管理员缓存。 */
    private final RoomRoleCache roles;
    /** 房间变更审计。 */
    private final RoomOperationLogService history;
    /** 提交后广播的角色变化。 */
    private final RoomEventPublisher publisher;

    /** 复用正常解散、角色失效和广播所用的房间组件。 */
    RoomAccountCancellationListener(RoomInfoMapper rooms, RoomDissolveRequestMapper requests, RoomAdminMapper admins,
                                    RoomFollowMapper follows, RoomLifecycleService lifecycle, RoomRoleCache roles,
                                    RoomOperationLogService history, RoomEventPublisher publisher) {
        this.rooms = rooms;
        this.requests = requests;
        this.admins = admins;
        this.follows = follows;
        this.lifecycle = lifecycle;
        this.roles = roles;
        this.history = history;
        this.publisher = publisher;
    }

    /** 先锁定房主的有效房间，和审核、到期处理、运营解散串行执行。 */
    @EventListener
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.MANDATORY)
    public void onCancelled(AccountCancelledEvent event) {
        String user = event.userId();
        var reason = RoomDissolveReviewStatus.OWNER_CANCELLED;
        for (var room : rooms.activeByOwner(user)) {
            String roomNo = room.getRoomNo();
            // 没有待审申请时只解散房间，不制造申请和审核人员。
            requests.ownerCancelled(roomNo, reason.getSystemRemark());
            lifecycle.close(roomNo);
            history.system(roomNo, RoomOperationType.DISSOLVE, Map.of("ownerUserId", user, "reason", reason.name()));
        }
        for (String room : admins.roomsOf(user)) {
            removeAdmin(room, user);
        }
        follows.deleteByUserId(user);
    }

    /** 等待房间锁期间可能已经被撤权或解散，只为实际发生的解除操作记录日志并广播。 */
    private void removeAdmin(String roomNo, String user) {
        var room = rooms.lock(roomNo);
        // 已解散房间也要移除本人授权，不再广播角色变更。
        int removed = admins.remove(roomNo, user);
        if (removed == 0 || room == null || !RoomStatus.ACTIVE.matches(room.getStatus())) {
            return;
        }
        history.system(roomNo, RoomOperationType.REMOVE_ADMIN, Map.of("userId", user));
        roles.invalidateAdmins(roomNo);
        publisher.roleChanged(roomNo, user, RoomRole.MEMBER);
    }
}
