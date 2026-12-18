package com.voice.user.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.error.BizException;
import com.voice.user.dao.UserMomentImageMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.dataobject.UserMomentImageDO;
import com.voice.user.enums.OutboxFrameType;
import com.voice.user.service.BizOutboxPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 校验动态审核聚合、作者通知和查询权限。
 *
 * @author scx
 */
class MomentPublishResultTest {
    /** 帖级状态持久化。 */
    private final UserMomentMapper moments = mock(UserMomentMapper.class);
    /** 图片审核记录。 */
    private final UserMomentImageMapper images = mock(UserMomentImageMapper.class);
    /** 作者定向通知。 */
    private final BizOutboxPublisher outbox = mock(BizOutboxPublisher.class);
    /** 审核回调入口。 */
    private final MomentImageReviewServiceImpl reviews = new MomentImageReviewServiceImpl();
    /** 两张图片的待审动态。 */
    private final UserMomentDO row = new UserMomentDO();

    /** 模拟同一作者提交的两张图片。 */
    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(reviews, "moments", moments);
        ReflectionTestUtils.setField(reviews, "images", images);
        ReflectionTestUtils.setField(reviews, "outbox", outbox);
        ReflectionTestUtils.setField(reviews, "json", new ObjectMapper());
        row.setId(7L);
        row.setUserId("01234567");
        row.setStatus("PENDING");
        row.setImageCount(2);
        var image = new UserMomentImageDO();
        image.setMomentId(7L);
        when(images.findByResourceId(9L)).thenReturn(image);
        when(moments.lockForReview(7L)).thenReturn(row);
        when(images.completeByResourceId(eq(9L), any(), any())).thenReturn(1);
        when(moments.updateReviewStatus(eq(7L), any(), any())).thenReturn(1);
        when(images.lockReviewStatuses(7L)).thenReturn(List.of("REJECTED", "REJECTED"));
    }

    /** 纯图全拒绝时仅向作者发送失败结果。 */
    @Test
    void rejectsOnlyImages() {
        reviews.onImageReviewed(9L, false);
        verify(moments).updateReviewStatus(eq(7L), eq("FAILED"), any());
        verify(outbox).enqueue("01234567", OutboxFrameType.MOMENT_PUBLISH_RESULT,
                """
                {"type":"moment_publish_result","data":{"momentId":7,"status":"FAILED"}}""");
    }

    /** 文字保留，图片全拒绝也能发布。 */
    @Test
    void retainsText() {
        row.setContent("正文");
        reviews.onImageReviewed(9L, false);
        verify(moments).updateReviewStatus(eq(7L), eq("COMPLETED"), any());
    }

    /** 改判通过一张即可恢复。 */
    @Test
    void restoresAfterManualApproval() {
        row.setStatus("FAILED");
        when(images.lockReviewStatuses(7L)).thenReturn(List.of("PASSED", "REJECTED"));
        reviews.onImageReviewed(9L, true);
        verify(moments).updateReviewStatus(eq(7L), eq("COMPLETED"), any());
    }

    /** 未审完、已删除、结论未变化都不推送。 */
    @Test
    void skipsNonTransitions() {
        when(images.lockReviewStatuses(7L)).thenReturn(List.of("PENDING", "REJECTED"));
        reviews.onImageReviewed(9L, false);
        row.setStatus("DELETED");
        reviews.onImageReviewed(9L, false);
        row.setStatus("FAILED");
        when(images.lockReviewStatuses(7L)).thenReturn(List.of("REJECTED", "REJECTED"));
        reviews.onImageReviewed(9L, false);
        verifyNoInteractions(outbox);
    }

    /** 动态详情对失败帖和他人待审帖均不可见。 */
    @Test
    void restrictsVisibility() {
        var service = new MomentServiceImpl();
        ReflectionTestUtils.setField(service, "moments", moments);
        when(moments.selectById(7L)).thenReturn(row);
        assertThrows(BizException.class, () -> service.get(7L, "87654321"));
        row.setStatus("FAILED");
        assertThrows(BizException.class, () -> service.get(7L, "01234567"));
    }
}
