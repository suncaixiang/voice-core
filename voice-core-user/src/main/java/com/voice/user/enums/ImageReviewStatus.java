package com.voice.user.enums;

/**
 * 客户端看到的生效审核结果，与人工复审进度分开。
 *
 * @author scx
 */
public enum ImageReviewStatus {
    /** 尚无有效结论。 */
    PENDING,
    /** 当前允许公开。 */
    PASSED,
    /** 已拒绝，使用默认图。 */
    REJECTED;

    /** 只有关联业务后的资源才有展示状态，未知值不能放行原图。 */
    public static ImageReviewStatus fromResource(String status) {
        for (var value : MediaResourceStatus.values()) {
            if (value.matches(status)) {
                return switch (value) {
                    case REVIEWING -> PENDING;
                    case PASSED -> PASSED;
                    case REJECTED -> REJECTED;
                    case UPLOADED -> null;
                };
            }
        }
        return null;
    }
}
