package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.service.RoomSettingService;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

/**
 * 统一房间准入、房主复核以及管理员任命资格。在线身份始终按当前会话核对。
 *
 * @author scx
 */
@Component
class RoomAccessPolicy {
    /** 房间准入黑名单。 */
    @jakarta.annotation.Resource
    private RoomBlacklistStore blacklist;
    /** 同一房间的新增任命在行锁内按最新上限校验，房主不占名额。 */
    @Resource
    private RoomSettingService settings;
    /** 以数据库状态为准，避免关闭补偿期间放行旧缓存。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 任命管理员时读取目标账号的最新状态。 */
    @Resource
    private UserAccountMapper accounts;
    /** 登录对应的房间会话。 */
    @Resource
    private RoomSessionStore sessionStore;
    /** 在线状态和头像快照。 */
    @Resource
    private RoomSnapshots snapshots;
    /** 管理操作与撤权、解散使用同一把房间行锁。 */
    @Resource
    private RoomMemberSnapshot snapshot;
    /** 复核数据库中的管理员授权。 */
    @Resource
    private RoomAdminMapper relations;

    /** 原会话失效或切房时禁止续签，也不能沿用原房间权限。 */
    void requireCurrent(String roomNo, RoomSessionCommand command) {
        // 续签必须限定在原房间，拦截器校验时则由服务端确定房间号。
        if (roomNo == null) {
            throw new BizException(ErrorCode.ROOM_NOT_JOINED);
        }
        if (command.roomNo() != null && !roomNo.equals(command.roomNo())) {
            throw new BizException(ErrorCode.ROOM_SESSION_MISMATCH);
        }
        requireAccess(roomNo, command);
    }

    /**
     * 未完成资料的游客可旁听，其他未完成资料的账号不可进房。密码准入由进房脚本按当前角色和验密结果判断。
     */
    void requireAccess(String roomNo, RoomSessionCommand command) {
        if (!rooms.active(roomNo)) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        boolean guest = AccountType.GUEST.matches(command.accountType())
                && AccountStatus.INCOMPLETE.matches(command.status());
        // 非游客必须是正常账号。
        if (!guest && !AccountStatus.NORMAL.matches(command.status())) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
    }

    /** 申请和确认在验密前先检查黑名单。已确认会话在原子读取时检查，无需额外请求。 */
    void requireAdmission(RoomSessionCommand command) {
        requireAccess(command.roomNo(), command);
        blacklist.requireAllowed(command.roomNo(), command.userId());
    }

    /** 锁定房间后比对数据库中的房主，已删除房间不暴露原房主。 */
    static void requireOwner(RoomInfoDO room, String userId) {
        if (room == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        if (!userId.equals(room.getOwnerUserId())) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
    }

    /** 名单查询按已确认会话复核管理身份，避免持有主表排他锁查询账号。 */
    void requireManagedRoom(RoomSessionCommand operator) {
        RoomInfoDO room = rooms.getByRoomNo(operator.roomNo());
        if (room == null || !com.voice.room.enums.RoomStatus.ACTIVE.matches(room.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        if (!operator.userId().equals(room.getOwnerUserId()) && !relations.canEdit(operator.roomNo(), operator.userId())) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
    }

    /** 在业务事务内锁定有效房间，复核房主或管理员的当前会话及数据库授权。 */
    RoomInfoDO lockManagedRoom(RoomSessionCommand operator) {
        RoomInfoDO room = snapshot.lock(operator.roomNo());
        // 等待行锁期间可能已离房或被撤权，不能沿用请求入口的角色。
        RoomRole role = sessionStore.verify(room.getRoomNo(), operator).roomRole();
        boolean owner = role == RoomRole.OWNER && room.getOwnerUserId().equals(operator.userId());
        boolean admin = role == RoomRole.ADMIN && relations.isAdmin(room.getRoomNo(), operator.userId());
        if (!AccountType.REGULAR.matches(operator.accountType()) || !AccountStatus.NORMAL.matches(operator.status())
                || !(owner || admin)) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
        return room;
    }

    /** 持有房间行锁时复核踢出范围，绑定目标当前已确认的房间会话。 */
    String requireKickSession(RoomInfoDO room, String actor, String target) {
        String number = room.getRoomNo();
        String owner = room.getOwnerUserId();
        // 管理员不能相互踢出。听众、麦上成员和游客均按实际管理关系判断。
        if (actor.equals(target) || owner.equals(target)
                || (!owner.equals(actor) && relations.isAdmin(number, target))) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
        String sid = snapshots.onlineSession(number, target);
        if (sid == null) {
            throw new BizException(ErrorCode.TARGET_USER_UNAVAILABLE);
        }
        return sid;
    }

    /** 房主不能通过授权或撤权改变自己的角色。 */
    void requireAdminChange(RoomInfoDO room, String owner, String target) {
        requireOwner(room, owner);
        if (owner.equals(target)) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
    }

    /** 在事务内复核当前会话身份，游客不能变更管理员。 */
    void verifyOwner(RoomSessionCommand operator) {
        if (!AccountType.REGULAR.matches(operator.accountType()) || !AccountStatus.NORMAL.matches(operator.status())
                || sessionStore.verify(operator.roomNo(), operator).roomRole() != RoomRole.OWNER) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
    }

    /** 与账号注销统一先锁账号、再锁房间。已有授权仍按原逻辑幂等返回。 */
    UserAccountDO lockAdminTarget(String userId) {
        return accounts.lockRelationAccount(userId);
    }

    /**
     * 取消管理员不要求在线，只有新增时校验名额和账号。
     */
    void checkTarget(String roomNo, String targetUserId, int count, UserAccountDO user) {
        // 在房间行锁内直接读取数据库配置，避免缓存中的旧上限影响新增任命。
        blacklist.requireAllowed(roomNo, targetUserId);
        if (count >= settings.get().getAdminLimit()) {
            throw new BizException(ErrorCode.ROOM_ADMIN_LIMIT);
        }
        // 必须是在房的正常正式账号。
        if (user == null || !AccountType.REGULAR.matches(user.getAccountType())
                || !AccountStatus.NORMAL.matches(user.getStatus()) || !snapshots.online(roomNo, targetUserId)) {
            throw new BizException(ErrorCode.TARGET_USER_UNAVAILABLE);
        }
    }
}
