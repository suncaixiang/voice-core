package com.voice.room.service.impl;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.enums.RoomInfoField;
import com.voice.room.enums.RoomStatus;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.model.CoverReviewed;
import org.springframework.context.event.EventListener;

/**
 * 核对封面审核结果仍属于当前房间，记录审核并通知展示变化。
 *
 * @author scx
 */
@Service
public class RoomCoverReviewListener {
    /** 当前封面引用。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 审计记录。 */
    @Resource
    private RoomOperationLogService history;
    /** 展示变化通知。 */
    @Resource
    private RoomEventPublisher publisher;

    /** 仅锁定仍可能引用当前封面的候选房间，跳过已换图或已解散的记录。 */
    @EventListener
    public void reviewed(CoverReviewed event) {
        boolean changed = MediaResourceStatus.PASSED.matches(event.previous()) != MediaResourceStatus.PASSED.matches(event.current());
        for (String room : rooms.roomsUsingCover(event.key())) {
            var current = rooms.lock(room);
            if (current == null || !event.key().equals(current.getCoverKey()) || !RoomStatus.ACTIVE.matches(current.getStatus())) {
                continue;
            }
            history.review(room, event);
            if (changed) {
                publisher.changed(room, RoomInfoField.COVER_URL);
            }
        }
    }
}
