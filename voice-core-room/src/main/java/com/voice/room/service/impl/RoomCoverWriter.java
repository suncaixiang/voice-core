package com.voice.room.service.impl;

import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dao.MediaChangeRequestMapper;
import com.voice.user.dataobject.MediaChangeRequestDO;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.MediaReviewService;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 建房和房间资料修改共用的封面提交逻辑，调用方已插入或锁定房间。
 *
 * @author scx
 */
@Component
class RoomCoverWriter {
    /** 唯一绑定上传资源的申请。 */
    private final MediaChangeRequestMapper changes;
    /** 按房间原封面读取当前公开图。 */
    private final MediaResourceService resources;
    /** 领取上传资源并在提交后唤醒机审。 */
    private final MediaReviewService reviews;

    /** 申请、审核单和房间更新使用同一业务事务。 */
    RoomCoverWriter(MediaChangeRequestMapper changes, MediaResourceService resources, MediaReviewService reviews) {
        this.changes = changes;
        this.resources = resources;
        this.reviews = reviews;
    }

    /** 管理员可以管理多个房间，只沿锁内旧键替换这一个房间的申请。 */
    void submit(String submitter, String currentKey, MediaResourceDO cover) {
        String previous = replace(currentKey);
        long reviewId = reviews.open(cover);
        changes.insert(MediaChangeRequestDO.pending(submitter, ImageScene.ROOM_COVER, cover, previous, reviewId));
        reviews.runMachine(List.of(reviewId));
    }

    /** 已公开的旧图保留人工撤回资格，连续换图跳过中间的待审图片。 */
    private String replace(String currentKey) {
        if (currentKey == null) {
            return null;
        }
        var rows = resources.listCovers(List.of(currentKey));
        if (rows.isEmpty()) {
            return null;
        }
        var current = rows.getFirst();
        if (current.getStatus() == MediaResourceStatus.REVIEWING) {
            // 已使用过的房间封面不可再次领取，否则迟到的审核单可能命中另一间房。
            changes.cancelCover(current.getResourceId());
        }
        return current.publicKey();
    }
}
