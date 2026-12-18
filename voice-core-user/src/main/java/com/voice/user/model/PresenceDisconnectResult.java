package com.voice.user.model;

/**
 * 断开一条连接后的结果。
 *
 * @author scx
 */
public record PresenceDisconnectResult(
        /** 该账号是否从有有效连接变为全部失效。 */
        boolean becameOffline
) {
}
