package com.voice.user.model;

/**
 * 跨实例踢人通知。TARGET_ 前缀表示只关闭指定登录，兼容旧版保留登录通知。
 *
 * @author scx
 */
public record PresenceKickNotice(
        /** 被踢的 8 位用户号。 */
        String userId,
        /** 定向通知为待关闭登录，旧协议为保留登录。 */
        String sessionId,
        /** REPLACED 顶号，LOGOUT 退出。 */
        String reason
) {
    /**
     * 顶号。各实例只关 session 不匹配的本地连接。
     */
    public static final String REPLACED = "REPLACED";
    /**
     * 退出或注销。各实例关掉该账号全部本地连接。
     */
    public static final String LOGOUT = "LOGOUT";
    /**
     * 握手或心跳校验失败。
     */
    public static final String UNAUTHORIZED = "UNAUTHORIZED";

    /**
     * 编码成 Redis Pub/Sub 载荷。
     */
    public String payload() {
        // 退出时没有要保留的会话。空段必须留下，否则和缺段分不清。
        String kept = sessionId == null ? "" : sessionId;
        return userId + "|" + kept + "|" + reason;
    }

    /**
     * 解析踢人载荷。格式不对时为空。
     */
    public static PresenceKickNotice parse(String payload) {
        // 空载荷不是合法踢人通知，订阅方按没收到处理。
        if (payload == null || payload.isBlank()) {
            return null;
        }
        String[] parts = payload.split("\\|", -1);
        // 用户号、保留会话、原因三段缺一不可。少段说明被截断或格式变了。
        if (parts.length < 3) {
            return null;
        }
        try {
            return new PresenceKickNotice(parts[0], parts[1], parts[2]);
        } catch (RuntimeException ex) {
            // 脏数据不能让订阅线程挂掉，丢掉这一条即可。
            return null;
        }
    }
}
