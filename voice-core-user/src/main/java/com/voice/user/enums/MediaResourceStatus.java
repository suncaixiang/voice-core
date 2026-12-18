package com.voice.user.enums;

/**
 * 媒体资源状态。反馈附件免审，可重复使用。
 *
 * @author scx
 */
public enum MediaResourceStatus {
    /** 已上传，等待业务提交。 */
    UPLOADED,
    /** 审核中。还没有明确的生效结论。 */
    REVIEWING,
    /** 审核通过或场景免审，可直接使用。 */
    PASSED,
    /** 拒绝。人工通过可以纠正机审拒绝。 */
    REJECTED;

    /**
     * 是否为这个状态。
     *
     * @param value 库存的状态名
     * @return 相同则为 true
     */
    public boolean matches(String value) {
        return name().equals(value);
    }
}
