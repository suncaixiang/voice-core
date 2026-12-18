package com.voice.user.service;

/**
 * 动态图审核结束后更新该图和帖级状态。不走换图申请。
 *
 * @author scx
 */
public interface MomentImageReviewService {
    /**
     * 单张图按生效结论更新。全部图片都有明确结论后，待审帖改为审核完成。
     *
     * @param resourceId 图片资源主键
     * @param passed     true 通过，false 拒绝
     */
    void onImageReviewed(long resourceId, boolean passed);
}
