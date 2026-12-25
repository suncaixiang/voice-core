package com.voice.user.service;

import com.voice.user.model.MediaReviewDecision;

/**
 * 房间模块在审核事务内按当前封面复核申请及公开范围。
 *
 * @author scx
 */
public interface RoomCoverReviewService {
    /** 房间锁内核对封面引用，处理人工改判及已被替换的申请。 */
    void complete(MediaReviewDecision decision);
}
