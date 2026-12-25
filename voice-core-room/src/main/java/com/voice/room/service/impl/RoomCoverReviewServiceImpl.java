package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.media.ImageScene;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.enums.RoomInfoField;
import com.voice.user.dao.MediaChangeRequestMapper;
import com.voice.user.dataobject.MediaChangeRequestDO;
import com.voice.user.enums.MediaChangeStatus;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.model.MediaReviewDecision;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.RoomCoverReviewService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

/**
 * 按当前封面及待审时仍在使用的上一张图核对审核结果，记录实际公开变化。
 *
 * @author scx
 */
@Service
public class RoomCoverReviewServiceImpl implements RoomCoverReviewService {
    /** 当前封面所属的房间。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 换图申请与审核单一一绑定。 */
    @Resource
    private MediaChangeRequestMapper changes;
    /** 机审和人工的有效结论。 */
    @Resource
    private MediaResourceService resources;
    /** 审计记录。 */
    @Resource
    private RoomOperationLogService history;
    /** 公开地址变化通知。 */
    @Resource
    private RoomEventPublisher publisher;

    /** 和提交换图保持相同的加锁顺序，先锁房间，再核对申请与资源。 */
    @Override
    public void complete(MediaReviewDecision decision) {
        String room = lockRoom(decision);
        var change = changes.lockCover(decision.reviewId(), decision.resourceId());
        if (!accepts(change, decision)) {
            return;
        }
        var before = resources.complete(decision.resourceId(), decision.passed());
        var after = decision.passed() ? MediaResourceStatus.PASSED : MediaResourceStatus.REJECTED;
        // 机审完成后保留人工改判机会。
        if (change != null && decision.human()) {
            change.setStatus(decision.passed() ? MediaChangeStatus.PASSED.name() : MediaChangeStatus.REJECTED.name());
            changes.finish(change);
        }
        // 无引用的图片只保留审核结果。重复结论不记日志、不重发广播。
        if (room != null && before != after) {
            history.review(room, before, after, decision.reviewerId());
            if (publicCoverChanged(before, after, change)) {
                publisher.changed(room, RoomInfoField.COVER_URL);
            }
        }
    }

    /** 旧公开图被撤回时，仍在用该图过渡的房间也要刷新。 */
    private String lockRoom(MediaReviewDecision decision) {
        String room = rooms.lockByCover(decision.objectKey());
        if (room == null && !decision.passed()) {
            return rooms.lockByPreviousCover(decision.objectKey());
        }
        return room;
    }

    /** 历史封面没有申请，仍可审核。被替换的申请忽略迟到的机审，拒绝过期的人工操作。 */
    private static boolean accepts(MediaChangeRequestDO change, MediaReviewDecision decision) {
        if (change == null || MediaChangeStatus.REVIEWING.matches(change.getStatus())) {
            return true;
        }
        if (decision.human()) {
            throw new BizException(ErrorCode.CONFLICT, "封面申请已失效");
        }
        return false;
    }

    /** 通过、撤回会改变公开图。待审直接被拒时，只有仍在展示的旧图需要换成默认图。 */
    private boolean publicCoverChanged(MediaResourceStatus before, MediaResourceStatus after, MediaChangeRequestDO change) {
        if (before == MediaResourceStatus.PASSED || after == MediaResourceStatus.PASSED) {
            return true;
        }
        if (change == null || change.getPreviousKey() == null) {
            return false;
        }
        var previous = resources.find(ImageScene.ROOM_COVER, change.getPreviousKey());
        return previous != null && MediaResourceStatus.PASSED.matches(previous.getStatus());
    }
}
