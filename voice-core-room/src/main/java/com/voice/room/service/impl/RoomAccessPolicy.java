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

/**
 * 统一房间准入、房主复核以及管理员任命资格。在线身份始终按当前会话核对。
 *
 * @author scx
 */
@org.springframework.stereotype.Component
class RoomAccessPolicy {
    /** 同一房间的新增任命在行锁内按最新上限校验，房主不占名额。 */
    @Resource
    private RoomSettingService settings;
    /** 以数据库状态为准，避免关闭补偿期间放行旧缓存。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 任命管理员时读取目标账号的最新状态。 */
    @Resource
    private UserAccountMapper accounts;
    /** 在线状态和房间角色以服务端会话为准。 */
    @Resource
    private RoomMemberStore store;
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
     * 未完成资料的游客可旁听，其他未完成资料的账号不可进房。密码准入由进房脚本按当前角色和版本复核。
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

    /** 锁定房间后比对数据库中的房主，已删除房间不暴露原房主。 */
    static void requireOwner(RoomInfoDO room, String userId) {
        if (room == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        if (!userId.equals(room.getOwnerUserId())) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
    }

    /** 在业务事务内锁定有效房间，复核房主或管理员的当前会话及数据库授权。 */
    RoomInfoDO lockManagedRoom(RoomSessionCommand operator) {
        RoomInfoDO room = snapshot.lock(operator.roomNo());
        // 等待行锁期间可能已离房或被撤权，不能沿用请求入口的角色。
        RoomRole role = store.verify(room.getRoomNo(), operator).roomRole();
        boolean owner = role == RoomRole.OWNER && room.getOwnerUserId().equals(operator.userId());
        boolean admin = role == RoomRole.ADMIN && relations.admins(room.getRoomNo()).contains(operator.userId());
        if (!AccountType.REGULAR.matches(operator.accountType()) || !AccountStatus.NORMAL.matches(operator.status())
                || !(owner || admin)) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
        return room;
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
                || store.verify(operator.roomNo(), operator).roomRole() != RoomRole.OWNER) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
    }

    /**
     * 取消管理员不要求在线，只有新增时校验名额和账号。
     */
    void checkTarget(String roomNo, String targetUserId, int count) {
        // 在房间行锁内直接读取数据库配置，避免缓存中的旧上限影响新增任命。
        if (count >= settings.get().getAdminLimit()) {
            throw new BizException(ErrorCode.ROOM_ADMIN_LIMIT);
        }
        UserAccountDO user = accounts.getByUserId(targetUserId);
        // 必须是在房的正常正式账号。
        if (user == null || !AccountType.REGULAR.matches(user.getAccountType())
                || !AccountStatus.NORMAL.matches(user.getStatus()) || !store.online(roomNo, targetUserId)) {
            throw new BizException(ErrorCode.TARGET_USER_UNAVAILABLE);
        }
    }
}
