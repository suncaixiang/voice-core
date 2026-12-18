package com.voice.infrastructure.contentsecurity.enums;

/**
 * 图片审核状态。只有 PASS 可以发布公开资源。
 *
 * @author scx
 */
public enum ModerationStatus {
    /** 无风险或低风险，可以发布。 */
    PASS,
    /** 有风险、地址无效，或返回了无法判定为通过的结果。 */
    REJECT,
    /** 未配置、无权限、超时或审核服务异常。不能当成通过。 */
    UNAVAILABLE
}
