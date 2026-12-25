package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.voice.common.transaction.AfterCommit;
import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.service.RoomLifecycleService;
import com.voice.user.manager.CommittedTasks;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

/**
 * 房间解散清理、超时会话回收和声网撤权。
 *
 * @author scx
 */
@Service
public class RoomLifecycleServiceImpl implements RoomLifecycleService {
    /** 提交回调不得占用原连接等待新事务。 */
    @Resource
    private CommittedTasks tasks;
    /** 解散时清理黑名单。 */
    @jakarta.annotation.Resource
    private com.voice.room.dao.RoomBlacklistMapper blocks;
    /** 按房间号领取和完成关闭补偿任务。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 维护房间管理员关系。 */
    @Resource
    private RoomAdminMapper relations;
    /** 房间准入关闭和成员清理。 */
    @Resource
    private RoomCleanupStore cleanupStore;
    /** 声网听众凭证。 */
    @Resource
    private RoomRtcRevoker rtc;

    /** 统一提交解散状态和清理任务，只有提交成功后才通知房间成员。 */
    @Override
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.MANDATORY)
    public void close(String roomNo) {
        if (rooms.dissolve(roomNo, AppClock.now()) != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "房间已解散");
        }
        // 库里的管理员边先清，再关 Redis，避免旧会话确认成功。
        blocks.clear(roomNo);
        relations.clear(roomNo);
        // 解散状态与清理任务同事务提交，回滚时保留原房间在线状态。
        AfterCommit.recoverable(() -> {
            // 只同步关闭准入和广播。首次执行失败时扫描器会从同一个原子关闭步骤恢复。
            cleanupStore.beginClose(roomNo);
            tasks.closeRoom(() -> finishClose(roomNo));
        }, ex -> org.slf4j.LoggerFactory.getLogger(RoomLifecycleServiceImpl.class)
                .warn("解散后关闭准入等待补偿 roomNo={}", roomNo, ex));
    }

    /** 即时处理与定时补偿共用领取逻辑，失败后释放给下一轮重试。 */
    private void finishClose(String roomNo) {
        try {
            if (rooms.claimClose(roomNo, AppClock.now()) == 1) {
                cleanupStore.close(roomNo);
                rooms.finishClose(roomNo);
            }
        } catch (RuntimeException ex) {
            org.slf4j.LoggerFactory.getLogger(RoomLifecycleServiceImpl.class).warn("房间关闭等待重试 roomNo={}", roomNo, ex);
        }
    }

    @Override
    public void cleanup() {
        cleanupStore.cleanup();
    }

    /** 补偿只负责唤醒，领取与分批回收仍在关闭线程中串行处理单个房间。 */
    @Override
    public void retryClosures() {
        rooms.pendingClosures(AppClock.now()).forEach(room -> tasks.closeRoom(() -> finishClose(room)));
    }

    /** 与定时补偿竞争同一条任务，只有领取成功的线程才调用声网。 */
    @Override
    public void revokeNow(String task) {
        rtc.revoke(task);
    }

    @Override
    public void revokeExpired() {
        rtc.revokeExpired();
    }
}
