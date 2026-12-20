package com.voice.user.manager;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.security.TokenCodec;
import com.voice.infrastructure.config.VoiceProperties;
import com.voice.user.manager.LoginSessions.Issued;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.List;

import static com.voice.user.manager.LoginSessionScripts.eval;
import static com.voice.user.manager.LoginSessionScripts.issued;
import static com.voice.user.manager.LoginSessionScripts.key;
import static com.voice.user.manager.LoginSessionScripts.nonNegativeMillis;
import static com.voice.user.manager.LoginSessionScripts.number;
import static com.voice.user.manager.LoginSessionScripts.requiredMillis;
import static com.voice.user.manager.LoginSessionScripts.status;
import static com.voice.user.manager.LoginSessionScripts.unavailable;

/**
 * 只处理令牌轮换和刷新重试，不触发访问凭证续期。
 *
 * @author scx
 */
final class LoginTokenRefresh {
    /** 只记录异常类别和不可逆摘要前缀。 */
    private static final Logger LOG = LoggerFactory.getLogger(LoginTokenRefresh.class);
    /** 业务 Redis 客户端。 */
    private final RedissonClient redis;
    /** 每次刷新生成新的令牌对。 */
    private final SecureRandom random;
    /** 幂等响应的短期载荷编解码器。 */
    private final RefreshRetryCodec retryPayload;

    /** 与签发服务同时初始化，不为单次请求重复初始化编解码器。 */
    LoginTokenRefresh(RedissonClient redis, VoiceProperties properties, SecureRandom random) {
        this.redis = redis;
        this.random = random;
        this.retryPayload = new RefreshRetryCodec(properties, random);
    }

    /**
     * 用 Refresh Token 轮换一对新凭证。不延长会话，旧 Refresh Token 不能再签发另一对。
     */
    Issued refresh(String refreshToken, VoiceProperties.Token config, String prefix, Clock clock) {
        // 形态不对的 Refresh Token 不进 Redis，也不占用轮换次数。
        if (!TokenCodec.acceptable(refreshToken)) {
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID_OR_EXPIRED);
        }
        String accessToken = TokenCodec.newToken(random);
        String nextRefresh = TokenCodec.newToken(random);
        String oldHash = TokenCodec.hash(refreshToken);
        String cipher = retryPayload.encrypt(accessToken, nextRefresh);
        String raw = eval(redis, LoginSessionScripts.REFRESH, List.of(key(prefix, "refresh", oldHash), key(prefix, "refresh-used", oldHash), key(prefix, "revoked-refresh", oldHash)),
                prefix,
                Long.toString(clock.millis()),
                oldHash,
                TokenCodec.hash(accessToken),
                TokenCodec.hash(nextRefresh),
                cipher,
                Long.toString(requiredMillis(config.getAccessTokenTtl())),
                Long.toString(requiredMillis(config.getAccessTokenGracePeriod())),
                Long.toString(requiredMillis(config.getRefreshUsedTtl())),
                Long.toString(nonNegativeMillis(config.getRefreshIdempotencyTtl())),
                config.isRefreshReplayDetection() ? "1" : "0",
                Integer.toString(Math.max(1, config.getRefreshRateLimit())),
                Long.toString(requiredMillis(config.getRefreshRateWindow())),
                Long.toString(requiredMillis(config.getSessionTtl())));
        return fromRefresh(clock, raw, accessToken, nextRefresh, oldHash);
    }

    /** 按原子轮换状态解释首次成功、幂等、重放与失效。 */
    private Issued fromRefresh(Clock clock, String raw, String accessToken, String refreshToken, String oldHash) {
        String code = status(raw);
        return switch (code) {
            case "OK" -> rotated(clock, raw, accessToken, refreshToken);
            case "IDEMPOTENT" -> retryResult(clock, raw);
            case "REUSED" -> reused(oldHash);
            default -> throw failure(code);
        };
    }

    /** 保留会话撤销、限流、凭证失效三类错误，未知响应按服务不可用处理。 */
    private static BizException failure(String code) {
        return switch (code) {
            case "REVOKED" -> new BizException(ErrorCode.SESSION_REVOKED);
            case "RATE" -> new BizException(ErrorCode.TOO_MANY_REQUESTS);
            case "INVALID" -> new BizException(ErrorCode.REFRESH_TOKEN_INVALID_OR_EXPIRED);
            default -> unavailable();
        };
    }

    /** 新签发必须带回两个过期时间、用户号和会话编号。 */
    private static Issued rotated(Clock clock, String raw, String accessToken, String refreshToken) {
        String[] parts = raw.split("\\|", -1);
        if (parts.length < 5) {
            throw unavailable();
        }
        return issued(clock, accessToken, refreshToken, number(parts[1]), number(parts[2]), parts[3], parts[4]);
    }

    /** 缓存中的刷新凭证必须仍属于脚本读取到的当前轮换，防止迟到响应覆盖新凭证。 */
    private Issued retryResult(Clock clock, String raw) {
        String[] parts = raw.split("\\|", 5);
        if (parts.length != 5) {
            throw unavailable();
        }
        String[] pair = retryPayload.decrypt(parts[4]);
        // 只核对摘要，不在日志中输出令牌，也不撤销后续轮换产生的有效会话。
        if (!TokenCodec.hash(pair[1]).equals(parts[3])) {
            throw new BizException(ErrorCode.REFRESH_SUPERSEDED);
        }
        return issued(clock, pair[0], pair[1], number(parts[1]), number(parts[2]), "", "");
    }

    /** 重放只记录摘要前缀，禁止输出完整凭证。 */
    private Issued reused(String oldHash) {
        // 超过重试窗口再次拿旧 Refresh Token，按重放处理，不当作网络重试。
        LOG.warn("refresh token replay hashPrefix={}", oldHash.substring(0, 8));
        throw new BizException(ErrorCode.REFRESH_TOKEN_REUSED);
    }
}
