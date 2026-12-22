package com.voice.user.enums;

/**
 * 出站帧在 Outbox 里的发布状态。
 *
 * @author scx
 */
public enum OutboxStatus {
    /** 事务已写入，尚未发到 Redis。 */
    PENDING,
    /** 持有时限和编号的发布任务。 */
    PROCESSING,
    /** 已达重试上限，等待人工处理。 */
    FAILED,
    /** 已发到 Redis。 */
    SENT,
    /** 举报回执已经由接收端确认。 */
    ACKED;

    /**
     * 是否等于库里的状态。
     */
    public boolean matches(String value) {
        return name().equals(value);
    }
}
