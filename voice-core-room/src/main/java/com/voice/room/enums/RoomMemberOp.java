package com.voice.room.enums;

import com.voice.infrastructure.redis.RedisScripts;

/**
 * 房间成员 Redis 脚本操作。每个操作对应一个独立的脚本入口。
 *
 * @author scx
 */
public enum RoomMemberOp {
    /** 申请进房或续签。 */
    JOIN("join"),
    /** 确认进房并计入在线。 */
    CONFIRM("confirm"),
    /** 离开指定会话。 */
    LEAVE("leave"),
    /** 踢出指定在线成员并限制重新进房。 */
    KICK("kick"),
    /** 清理指定登录关联的房间及待确认申请。 */
    LEAVE_BY_LOGIN_SESSION("leave-by-login-session"),
    /** 广播管理员身份变更。 */
    ADMIN("admin"),
    /** 解散后清会话。 */
    CLOSE("close"),
    /** 清理超时心跳。 */
    EXPIRE("expire");

    /** 日志中的业务操作名。 */
    private final String operation;

    /** 初始化时读取一次，执行时不再访问文件。 */
    private final String source;

    RoomMemberOp(String code) {
        this.operation = code;
        this.source = RedisScripts.load("room/" + code + ".lua");
    }

    /** 当前操作专属的 Lua 源码。 */
    public String script() {
        return source;
    }

    /**
     * 取得业务操作名。
     */
    public String code() {
        return operation;
    }
}
