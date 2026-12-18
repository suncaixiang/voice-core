package com.voice.user.model;

/**
 * 建立一条在线连接后的结果。
 *
 * @author scx
 */
public record PresenceConnectResult(
        /** 服务端生成的连接编号。 */
        String connectionId,
        /** 本条连接到期时间，Unix 毫秒。 */
        long expireAt,
        /** 该账号是否从没有任何有效连接变为在线。 */
        boolean becameOnline
) {
}
