package com.voice.user.manager;

import com.voice.infrastructure.redis.RedisScripts;

/**
 * 登录会话的 Redis Lua。单机 Redis 串行执行脚本，轮换、续期和注销都在一次脚本里完成。
 *
 * @author scx
 */
final class LoginSessionScripts {
    /** 签发登录凭证并替换旧会话。 */
    static final String ISSUE = RedisScripts.load("login/issue.lua");
    /** 校验访问令牌并按间隔续期。 */
    static final String RENEW = RedisScripts.load("login/renew.lua");
    /** 轮换凭证并检测刷新令牌重放。 */
    static final String REFRESH = RedisScripts.load("login/refresh.lua");
    /** 按登录编号撤销会话。 */
    static final String REVOKE = RedisScripts.load("login/revoke.lua");

    private LoginSessionScripts() {
    }
}
