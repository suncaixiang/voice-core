package com.voice.user.model;

/**
 * 跨实例业务推送。只推帧，不关连接，也不改在线 TTL。
 *
 * @author scx
 */
public record PresencePushNotice(
        /** 接收人的 8 位用户号。 */
        String userId,
        /** 发给客户端的 JSON 帧。 */
        String frame
) {
    /**
     * 编码成 Redis Pub/Sub 载荷。帧里可以有竖线，所以只拆第一段。
     */
    public String payload() {
        // 帧体里可以有竖线，所以用户号后面整段都是帧，空帧也要留出分隔。
        String body = frame == null ? "" : frame;
        return userId + "|" + body;
    }

    /**
     * 解析推送载荷。格式不对时为空。
     */
    public static PresencePushNotice parse(String payload) {
        // 空载荷不是合法推送，订阅方按没收到处理。
        if (payload == null || payload.isBlank()) {
            return null;
        }
        int split = payload.indexOf('|');
        // 只拆第一段。用户号不能空，帧体也不能空，否则对端无从投递。
        if (split <= 0 || split == payload.length() - 1) {
            return null;
        }
        try {
            return new PresencePushNotice(payload.substring(0, split), payload.substring(split + 1));
        } catch (RuntimeException ex) {
            // 脏数据不能让订阅线程挂掉，丢掉这一条即可。
            return null;
        }
    }
}
