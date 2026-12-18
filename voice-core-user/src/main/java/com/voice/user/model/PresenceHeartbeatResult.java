package com.voice.user.model;

/**
 * 心跳结果。拒绝时 accepted 为 false，不得把人拉回在线。
 *
 * @author scx
 */
public record PresenceHeartbeatResult(
        /** 心跳是否被接受。 */
        boolean accepted,
        /** 刷新后的到期时间，Unix 毫秒。拒绝时为 0。 */
        long expireAt,
        /** 连接心跳时存在房间确认标记，房间续期还需独立复核。 */
        boolean roomJoined
) {
    /** 仅处理连接的调用方默认不触发房间续期。 */
    public PresenceHeartbeatResult(boolean accepted, long expireAt) {
        this(accepted, expireAt, false);
    }

    /**
     * 迟到心跳、会话已失效或连接不匹配。
     */
    public static PresenceHeartbeatResult reject() {
        return new PresenceHeartbeatResult(false, 0L);
    }

    /**
     * 心跳成功，连接有效期已刷新。
     */
    public static PresenceHeartbeatResult ok(long expireAt) {
        return new PresenceHeartbeatResult(true, expireAt);
    }
}
