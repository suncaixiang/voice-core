package com.voice.user.model;

/**
 * 已校验的图片审核结论，供各场景在同一事务内写回。
 *
 * @author scx
 */
public record MediaReviewDecision(
        /** 审核单编号，区分同一张图片取消后重新提交的申请。 */
        long reviewId,
        /** 图片资源编号。 */
        long resourceId,
        /** 当前是否公开原图。 */
        boolean passed,
        /** 是否已由人工定案。 */
        boolean human) {
}
