package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomStatus;
import jakarta.annotation.Resource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 读取房间成员快照。回填和管理员写入复用同一数据库行锁，防止旧权限重新进入缓存。
 *
 * @author scx
 */
@org.springframework.stereotype.Component
class RoomMemberSnapshot {
    /** 房间行锁及管理员关联。 */
    @Resource
    private RoomAdminMapper relations;
    /** 事务结束时释放房间行锁。 */
    @Resource
    private TransactionTemplate transactions;
    /** 只在快照未就绪时重新加载。 */
    @Resource
    private RoomMemberStore store;

    /** 热路径直接执行 Lua，仅在缓存未就绪时加锁回填并重试一次。 */
    <T> T read(String roomNo, java.util.function.Supplier<T> action) {
        try {
            return action.get();
        } catch (BizException ex) {
            if (ex.errorCode() != ErrorCode.BUSY) {
                throw ex;
            }
            load(roomNo);
            return action.get();
        }
    }

    /**
     * 与房主变更管理员使用同一把锁，防止缓存回填覆盖并发撤销。
     */
    void load(String roomNo) {
        if (!store.ready(roomNo)) {
            transactions.executeWithoutResult(tx -> {
                RoomInfoDO row = lock(roomNo);
                // 进锁后再看一次，避免重复回填。
                if (!store.ready(roomNo)) {
                    store.cache(row, relations.admins(roomNo));
                }
            });
        }
    }

    /**
     * 锁定未解散的房间，串行校验管理员名额。
     */
    RoomInfoDO lock(String roomNo) {
        RoomInfoDO row = relations.lock(roomNo);
        if (row == null || !RoomStatus.ACTIVE.matches(row.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        return row;
    }
}
