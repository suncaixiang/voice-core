package com.voice.user.manager;

import com.voice.infrastructure.redis.RedisScripts;

/**
 * 用户在线状态的 Redis Lua。时钟一律用 TIME，Java 不把本机时间当 score。
 *
 * @author scx
 */
public final class PresenceScripts {
    /** 登记连接并分配上线序号。 */
    public static final String CONNECT = RedisScripts.load("presence/connect.lua");
    /** 校验登录并刷新有效连接。 */
    public static final String HEARTBEAT = RedisScripts.load("presence/heartbeat.lua");
    /** 移除指定连接并判断是否离线。 */
    public static final String DISCONNECT = RedisScripts.load("presence/disconnect.lua");
    /** 清理失效登录并通知踢人。 */
    public static final String INVALIDATE = RedisScripts.load("presence/invalidate.lua");
    /** 复核并清理到期候选。 */
    public static final String CLEANUP_EXPIRED = RedisScripts.load("presence/cleanup-expired.lua");

    private PresenceScripts() {
    }
}
