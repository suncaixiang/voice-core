package com.voice.user.manager;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.redis.RedisScripts;
import com.voice.user.manager.LoginSessions.Issued;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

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

    /** 只记录异常类别和不可逆摘要前缀。 */
    private static final Logger LOG = LoggerFactory.getLogger(LoginSessionScripts.class);
    /** 按本次登录的完整前缀定位索引。 */
    static String key(String prefix, String kind, String id) {
        return prefix + kind + ":" + id;
    }

    /** 执行原有原子脚本，保持不可用和凭证失效的错误语义。 */
    static String eval(RedissonClient redis, String script, List<String> keys, String... args) {
        try {
            String result = RedisScripts.text(redis, script, keys, args);
            // 空结果说明脚本没跑完或 Redis 把错误吞了，不能当成凭证无效。
            if (result == null || result.isBlank()) {
                throw unavailable();
            }
            return result;
        } catch (BizException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            // Redis 故障按服务不可用，避免客户端误以为要重新登录。
            LOG.error("auth redis failed", ex);
            throw new BizException(ErrorCode.AUTH_SERVICE_UNAVAILABLE, ErrorCode.AUTH_SERVICE_UNAVAILABLE.message(), ex);
        }
    }

    /** 提取状态，后面的业务字段按各自操作解释。 */
    static String status(String raw) {
        int cut = raw.indexOf('|');
        return cut < 0 ? raw : raw.substring(0, cut);
    }

    /** 会话服务不可用，客户端不应丢弃有效登录。 */
    static BizException unavailable() {
        return new BizException(ErrorCode.AUTH_SERVICE_UNAVAILABLE);
    }

    /** 必填的凭证有效期必须为正数。 */
    static long requiredMillis(Duration duration) {
        // 有效期没配或配成 0，签发出来的凭证会立刻失效，直接拒绝启动这条路径。
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw new BizException(ErrorCode.INTERNAL, "登录凭证有效期未配置");
        }
        return duration.toMillis();
    }

    /** 允许关闭的时间窗口统一取非负毫秒。 */
    static long nonNegativeMillis(Duration duration) {
        // 幂等窗口可以关。没配或配成负数时按 0，不把负 TTL 写进 Redis。
        if (duration == null || duration.isNegative()) {
            return 0;
        }
        return duration.toMillis();
    }

    /** 解析脚本时间字段，非法结果按服务不可用处理。 */
    static long number(String raw) {
        try {
            return Long.parseLong(raw);
        } catch (RuntimeException ex) {
            // 过期时间不是数字说明脚本返回坏了，按服务不可用而不是凭证无效。
            throw new BizException(ErrorCode.AUTH_SERVICE_UNAVAILABLE, ErrorCode.AUTH_SERVICE_UNAVAILABLE.message(), ex);
        }
    }

    /** 依据当前时钟返回剩余有效秒数。 */
    static Issued issued(Clock clock, String accessToken, String refreshToken, long accessExp, long sessionExp, String userId, String sessionId) {
        return new Issued(accessToken, refreshToken, secondsLeft(clock, accessExp), secondsLeft(clock, sessionExp), sessionExp, userId, sessionId);
    }

    /** 只在仍有效时将不足一秒的余量上取为一秒。 */
    private static long secondsLeft(Clock clock, long expiresAt) {
        long left = expiresAt - clock.millis();
        // 已经到期时剩余秒数是 0，客户端应立刻刷新或重新登录。
        if (left <= 0) {
            return 0;
        }
        long seconds = left / 1000;
        // 不足一秒仍给 1，避免客户端把还没到期的凭证当成已经过期。
        return seconds == 0 ? 1 : seconds;
    }
}
