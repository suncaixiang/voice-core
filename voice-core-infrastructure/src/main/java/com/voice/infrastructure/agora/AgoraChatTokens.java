package com.voice.infrastructure.agora;

import com.voice.infrastructure.agora.token.ChatTokenPacker;

import java.time.Duration;

/**
 * 签发 Agora Chat Token。App Token 只给 REST，User Token 给 SDK。
 *
 * @author scx
 */
public final class AgoraChatTokens {
    private AgoraChatTokens() {
    }

    /**
     * 签给 Chat SDK 的 User Token。userId 用声网 username。
     *
     * @param properties 项目配置
     * @param userId     声网 username
     * @param ttl        有效期
     * @return Token 字符串
     */
    public static String userToken(AgoraChatProperties properties, String userId, Duration ttl) {
        return ChatTokenPacker.userToken(properties.getAppId().strip(), properties.getAppCertificate().strip(),
                userId, seconds(ttl));
    }

    /**
     * 调 Chat REST 用的 App Token。不要返回给客户端。
     */
    public static String appToken(AgoraChatProperties properties) {
        return ChatTokenPacker.appToken(properties.getAppId().strip(), properties.getAppCertificate().strip(),
                seconds(properties.getAppTokenTtl()));
    }

    /**
     * 有效期秒数。最短 1 秒，最长 24 小时。
     */
    public static int seconds(Duration ttl) {
        // 没配或配成 0 以下时用 24 小时，避免签出已经过期的 Token。
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            return (int) Duration.ofHours(24).toSeconds();
        }
        long seconds = ttl.toSeconds();
        // 不足 1 秒的有效期声网会当成立刻过期，抬到 1 秒。
        if (seconds < 1) {
            return 1;
        }
        long max = Duration.ofHours(24).toSeconds();
        // 声网侧最长认 24 小时，更长的有效期签出来也会被截断。
        return (int) Math.min(seconds, max);
    }
}
