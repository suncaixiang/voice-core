package com.voice.room.service.impl;

import com.voice.room.service.RoomLifecycleService;
import com.voice.common.text.AppClock;
import com.voice.common.transaction.AfterCommit;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dao.RoomAdminMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;


/**
 * 房间解散清理、超时会话回收和声网撤权。
 *
 * @author scx
 */
@Service
public class RoomLifecycleServiceImpl implements RoomLifecycleService {
    /** 按房间号领取和完成关闭补偿任务。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 维护房间管理员关系。 */
    @Resource
    private RoomAdminMapper relations;
    /** 在线状态和管理员缓存。 */
    @Resource
    private RoomMemberStore store;
    /** 声网听众凭证。 */
    @Resource
    private RoomRtc rtc;

    @Override
    public void close(String roomNo) {
        // 库里的管理员边先清，再关 Redis，避免旧会话确认成功。
        relations.clear(roomNo);
        // 解散状态与清理任务同事务提交，回滚时保留原房间在线状态。
        AfterCommit.run(() -> finishClose(roomNo));
    }

    /** 即时处理与定时补偿共用领取逻辑，失败后释放给下一轮重试。 */
    private void finishClose(String roomNo) {
        try {
            if (rooms.claimClose(roomNo, AppClock.now()) == 1) {
                store.close(roomNo);
                rooms.finishClose(roomNo);
            }
        } catch (RuntimeException ex) {
            org.slf4j.LoggerFactory.getLogger(RoomLifecycleServiceImpl.class).warn("房间关闭等待重试 roomNo={}", roomNo, ex);
        }
    }

    @Override
    public void cleanup() {
        store.cleanup();
        rooms.pendingClosures(AppClock.now()).forEach(this::finishClose);
    }

    @Override
    public void revokeExpired() {
        rtc.revokeExpired();
    }
}
