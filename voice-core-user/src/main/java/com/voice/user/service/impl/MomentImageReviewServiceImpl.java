package com.voice.user.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.text.AppClock;
import com.voice.user.dao.UserMomentImageMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.dataobject.UserMomentImageDO;
import com.voice.user.enums.MomentImageStatus;
import com.voice.user.enums.MomentStatus;
import com.voice.user.enums.OutboxFrameType;
import com.voice.user.manager.PushFrames;
import com.voice.user.service.BizOutboxPublisher;
import com.voice.user.service.MomentImageReviewService;
import jakarta.annotation.Resource;
import org.springframework.context.annotation.Import;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 动态图审核结论写回该图。在审核事务内更新整帖状态和作者通知。
 *
 * @author scx
 */
@Service
@Import(BizOutboxPublisherImpl.class)
public class MomentImageReviewServiceImpl implements MomentImageReviewService {
    /** 动态图。 */
    @Resource
    private UserMomentImageMapper images;
    /** 动态帖。 */
    @Resource
    private UserMomentMapper moments;

    /** 审核事务提交后向作者推送结果。 */
    @Resource
    private BizOutboxPublisher outbox;
    /** 出站帧序列化器。 */
    @Resource
    private ObjectMapper json;

    /** 机审和人工改判共用审核事务，先锁帖再更新图片。 */
    @Override
    public void onImageReviewed(long resourceId, boolean passed) {
        UserMomentImageDO image = images.findByResourceId(resourceId);
        if (image == null) {
            return;
        }
        var moment = moments.lockForReview(image.getMomentId());
        String status = (passed ? MomentImageStatus.PASSED : MomentImageStatus.REJECTED).name();
        // 删除后仍记录单图结论，但不能恢复动态或推送结果。
        if (images.completeByResourceId(resourceId, status, AppClock.now()) == 0
                || moment == null || MomentStatus.DELETED.matches(moment.getStatus())) {
            return;
        }
        refreshPublishStatus(moment);
    }

    /** 按锁内最新图片结论更新动态，状态和通知在同一事务提交。 */
    private void refreshPublishStatus(UserMomentDO moment) {
        List<String> states = images.lockReviewStatuses(moment.getId());
        // 全部结论到齐才结束上传，防止部分图片尚未处理时误判失败。
        if (states.size() != moment.getImageCount() || states.contains(MomentImageStatus.PENDING.name())) {
            return;
        }
        boolean hasText = moment.getContent() != null && !moment.getContent().isBlank();
        MomentStatus result = hasText || states.contains(MomentImageStatus.PASSED.name())
                ? MomentStatus.COMPLETED : MomentStatus.FAILED;
        // 人工改判也可改变最终状态，相同结论不重复发通知。
        if (!result.matches(moment.getStatus())
                && moments.updateReviewStatus(moment.getId(), result.name(), AppClock.now()) == 1) {
            outbox.enqueue(moment.getUserId(), OutboxFrameType.MOMENT_PUBLISH_RESULT,
                    PushFrames.momentPublishResult(json, moment.getId(), result));
        }
    }
}
