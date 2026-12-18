package com.voice.user.im.model;

/**
 * 签给客户端的 Chat User Token。不含 App Token。
 *
 * @author scx
 */
public record ImCredential(
        /** 声网 App ID。 */
        String appId,
        /** 声网 username。 */
        String imUserId,
        /** Chat User Token。 */
        String token,
        /** 过期时间，毫秒时间戳。 */
        long expireAt
) {
}
