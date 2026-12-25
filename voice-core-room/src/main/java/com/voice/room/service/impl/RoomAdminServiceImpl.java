package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomOperationType;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomMemberListView;
import com.voice.room.model.RoomMemberPageView;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.service.RoomAdminService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 管理员名单和任命、撤销。
 *
 * @author scx
 */
@Service
public class RoomAdminServiceImpl implements RoomAdminService {
    /** 与本次写入同事务保存变更记录 */
    @jakarta.annotation.Resource
    private RoomOperationLogService history;
    /** 角色变化随业务事务写入待办。 */
    @Resource
    private RoomEventPublisher publisher;
    /** 业务准入和敏感写入前的身份复核。 */
    @Resource
    private RoomAccessPolicy access;
    /** 管理员写入与缓存回填复用同一房间锁。 */
    @Resource
    private RoomMemberSnapshot snapshot;
    /** 维护房间管理员关系。 */
    @Resource
    private RoomAdminMapper relations;
    /** 管理员写入与缓存回填共用房间行锁。 */
    @Resource
    private TransactionTemplate transactions;
    /** 房主和管理员缓存。 */
    @Resource
    private RoomRoleCache roleCache;
    /** 成员和管理员名单。 */
    @Resource
    private RoomRoster roster;
    /** 在线状态和头像快照。 */
    @Resource
    private RoomSnapshots snapshots;
    /** 成员名单和管理员名单共用的公开资料装配。 */
    @Resource
    private RoomMemberProfiles profiles;

    @Override
    public RoomMemberPageView admins(String roomNo) {
        // 配置调低后仍要看到全部已有管理员，便于房主移除。
        RoomMemberListView raw = snapshot.read(roomNo, () -> roster.admins(roomNo));
        return new RoomMemberPageView(raw.version(), profiles.load(raw.list()), null);
    }

    /** 添加前在房间锁内检查授权、名额、黑名单和目标在房状态。 */
    @Override
    public void addAdmin(RoomSessionCommand operator, String targetUserId) {
        String room = operator.roomNo();
        transactions.executeWithoutResult(tx -> {
            // 注销会释放所有授权，等待期间目标账号可能已经失效。
            var target = access.lockAdminTarget(targetUserId);
            var row = lockForChange(operator, targetUserId);
            if (relations.isAdmin(room, targetUserId)) {
                access.verifyOwner(operator);
                return;
            }
            access.checkTarget(room, targetUserId, relations.countAdmins(room), target);
            relations.add(room, targetUserId, operator.userId());
            history.record(row, operator.userId(), RoomOperationType.ADD_ADMIN,
                    null, java.util.Map.of("userId", targetUserId));
            // 等待写库期间房主可能切房，目标也可能离开。失败时撤回任命及日志。
            access.verifyOwner(operator);
            if (!snapshots.online(room, targetUserId)) {
                throw new BizException(ErrorCode.TARGET_USER_UNAVAILABLE);
            }
            roleCache.invalidateAdmins(room);
            publisher.roleChanged(room, targetUserId, RoomRole.ADMIN);
        });
    }

    /** 撤销管理员允许对方离线，不检查名额和目标账号状态。 */
    @Override
    public void removeAdmin(RoomSessionCommand operator, String targetUserId) {
        String room = operator.roomNo();
        transactions.executeWithoutResult(tx -> {
            var row = lockForChange(operator, targetUserId);
            if (!relations.isAdmin(room, targetUserId)) {
                access.verifyOwner(operator);
                return;
            }
            relations.remove(room, targetUserId);
            history.record(row, operator.userId(), RoomOperationType.REMOVE_ADMIN,
                    java.util.Map.of("userId", targetUserId), null);
            // 在事务内复核操作人，提交后才回填管理员缓存并广播。
            access.verifyOwner(operator);
            roleCache.invalidateAdmins(room);
            publisher.roleChanged(room, targetUserId, RoomRole.MEMBER);
        });
    }

    /** 与拉黑、解散共用房间行锁，锁定后再判断是否本房房主。 */
    private RoomInfoDO lockForChange(RoomSessionCommand operator, String targetUserId) {
        RoomInfoDO row = snapshot.lock(operator.roomNo());
        access.requireAdminChange(row, operator.userId(), targetUserId);
        return row;
    }
}
