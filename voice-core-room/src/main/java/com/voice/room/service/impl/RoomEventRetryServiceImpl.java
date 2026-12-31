package com.voice.room.service.impl;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import com.voice.room.dao.RoomEventTaskMapper;
import com.voice.room.enums.RoomEventType;
import com.voice.common.text.AppClock;
import com.voice.room.service.RoomEventRetryService;

/**
 * 按任务类型分发补偿，不在数据库事务中等待 Redis。
 *
 * @author scx
 */
@Service
public class RoomEventRetryServiceImpl implements RoomEventRetryService {
    /** 待处理事件。 */
    @Resource
    private RoomEventTaskMapper tasks;
    /** 公开变更通知。 */
    @Resource
    private RoomEventDelivery delivery;
    /** 原会话清理。 */
    @Resource
    private RoomRemovalService removals;

    /** 任务独立领取和失败，不阻塞后续任务。 */
    @Override
    public void retry() {
        for (var task : tasks.due(AppClock.now())) {
            try {
                var type = RoomEventType.fromName(task.getEventType());
                if (type == RoomEventType.ROOM_BLACKLISTED || type == RoomEventType.ROOM_FORCED_LEAVE) {
                    // 即时退房无需等待资料发布锁，补偿仍需复核原会话。
                    var now = AppClock.now().withNano(0);
                    var until = now.plusSeconds(15);
                    if (tasks.claim(task.getId(), now, until) == 1) {
                        removals.evictOriginal(task);
                        tasks.completeOwned(task.getId(), until);
                    }
                } else {
                    delivery.publish(task.getId());
                }
            } catch (RuntimeException ex) {
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("房间任务待重试 id={} type={}",
                        task.getId(), ex.getClass().getSimpleName());
            }
        }
    }
}
