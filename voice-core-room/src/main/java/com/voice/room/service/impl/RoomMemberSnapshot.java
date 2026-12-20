package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomStatus;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 读取房间成员快照。回填和管理员写入复用同一数据库行锁，防止旧权限重新进入缓存。
 *
 * @author scx
 */
@Component
class RoomMemberSnapshot {
    /** 准入失败时按房间回填黑名单。 */
    @jakarta.annotation.Resource
    private RoomBlacklistStore blacklist;
    /** 房间主表负责锁定单个房间。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 管理员关系。 */
    @Resource
    private RoomAdminMapper relations;
    /** 事务结束时释放房间行锁。 */
    @Resource
    private TransactionTemplate transactions;
    /** 房主和管理员缓存。 */
    @Resource
    private RoomRoleCache roleCache;
    /** 进房准入方式缓存。 */
    @Resource
    private RoomAccessCache accessCache;

    /** 进房申请与确认需要准入方式。 */
    <T> T admit(String roomNo, String userId, java.util.function.Supplier<T> action) {
        return retry(action, () -> {
            blacklist.requireAllowed(roomNo, userId);
            if (roleCache.rolesReady(roomNo) && accessCache.accessReady(roomNo)) {
                return;
            }
            transactions.executeWithoutResult(tx -> {
                RoomInfoDO row = lock(roomNo);
                loadRoles(row);
                if (!accessCache.accessReady(roomNo)) {
                    accessCache.cacheAccess(roomNo, row.getAccessType());
                }
            });
        });
    }

    /** 已确认会话要核对黑名单，房间改密不影响续签。 */
    <T> T readSession(String roomNo, String userId, java.util.function.Supplier<T> action) {
        return retry(action, () -> {
            blacklist.requireAllowed(roomNo, userId);
            if (!roleCache.rolesReady(roomNo)) {
                transactions.executeWithoutResult(tx -> loadRoles(lock(roomNo)));
            }
        });
    }

    /** 成员名单只依赖房主和管理员身份。 */
    <T> T read(String roomNo, java.util.function.Supplier<T> action) {
        return retry(action, () -> transactions.executeWithoutResult(tx -> loadRoles(lock(roomNo))));
    }

    /** 快照变化或缓存未就绪时最多重试一次。 */
    private <T> T retry(java.util.function.Supplier<T> action, Runnable reload) {
        try {
            return action.get();
        } catch (BizException ex) {
            // 读取期间角色已变化时直接重读，只有确实缺少缓存才进入行锁回填。
            if (ex.errorCode() == ErrorCode.BUSY) {
                reload.run();
            } else if (ex.errorCode() != ErrorCode.ROOM_LIST_CHANGED) {
                throw ex;
            }
            return action.get();
        }
    }

    /** 等待行锁时其他请求可能已经回填，禁止用旧值覆盖并发变更。 */
    private void loadRoles(RoomInfoDO row) {
        String roomNo = row.getRoomNo();
        if (!roleCache.ownerReady(roomNo)) {
            roleCache.cacheOwner(roomNo, row.getOwnerUserId());
        }
        loadAdminsIfMissing(roomNo);
    }

    /** 管理员变更提交后只刷新管理员名单。 */
    void loadAdmins(String roomNo) {
        if (!roleCache.adminsReady(roomNo)) {
            transactions.executeWithoutResult(tx -> {
                lock(roomNo);
                loadAdminsIfMissing(roomNo);
            });
        }
    }

    /** 在房间行锁内复核名单，避免重复查询数据库。 */
    private void loadAdminsIfMissing(String roomNo) {
        if (!roleCache.adminsReady(roomNo)) {
            roleCache.cacheAdmins(roomNo, relations.admins(roomNo));
        }
    }

    /**
     * 锁定未解散的房间，串行校验管理员名额。
     */
    RoomInfoDO lock(String roomNo) {
        RoomInfoDO row = rooms.lock(roomNo);
        if (row == null || !RoomStatus.ACTIVE.matches(row.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        return row;
    }
}
