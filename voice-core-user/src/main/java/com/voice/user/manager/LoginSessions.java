package com.voice.user.manager;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.security.TokenCodec;
import com.voice.infrastructure.config.VoiceProperties;
import com.voice.user.dto.ClientStamp;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static com.voice.user.manager.LoginSessionScripts.eval;
import static com.voice.user.manager.LoginSessionScripts.issued;
import static com.voice.user.manager.LoginSessionScripts.key;
import static com.voice.user.manager.LoginSessionScripts.nonNegativeMillis;
import static com.voice.user.manager.LoginSessionScripts.number;
import static com.voice.user.manager.LoginSessionScripts.requiredMillis;
import static com.voice.user.manager.LoginSessionScripts.status;
import static com.voice.user.manager.LoginSessionScripts.unavailable;

/**
 * 不透明 Access Token 和 Refresh Token。Redis 只存 SHA-256，原始凭证只在当次响应里返回。
 *
 * @author scx
 */
@Component
public class LoginSessions {
    private static final Logger log = LoggerFactory.getLogger(LoginSessions.class);

    @Resource
    private RedissonClient redis;
    @Resource
    private VoiceProperties properties;

    /** 同步通知依赖登录态的业务清理旧会话。 */
    @Resource
    private ApplicationEventPublisher events;

    private final SecureRandom random = new SecureRandom();
    private volatile Clock clock = Clock.systemUTC();
    /**
     * 测试时换成隔离前缀。线上保持空，使用配置里的 APP 前缀。
     */
    volatile String prefixOverride;
    /** 进程内共享的凭证轮换服务。 */
    private LoginTokenRefresh refreshTokens;

    /**
     * 准备刷新重试缓存的加密密钥，并核对会话有效期。
     */
    @PostConstruct
    public void init() {
        refreshTokens = new LoginTokenRefresh(redis, properties, random);
        Duration refreshTtl = token().getRefreshTokenTtl();
        Duration sessionTtl = token().getSessionTtl();
        if (refreshTtl != null && sessionTtl != null && !refreshTtl.equals(sessionTtl)) {
            // 会话和 Refresh Token 必须同时失效，实际 TTL 以 session-ttl 为准。
            log.warn("refresh-token-ttl is kept equal to session-ttl");
        }
    }

    /**
     * 登录成功后签发一对新凭证。同一账号的旧会话会被覆盖。
     */
    public Issued issue(String userId, ClientStamp client) {
        String accessToken = newToken(random);
        String refreshToken = newToken(random);
        String sessionId = UUID.randomUUID().toString().replace("-", "");
        long now = now();
        long sessionTtl = requiredMillis(token().getSessionTtl());
        long accessTtl = Math.min(requiredMillis(token().getAccessTokenTtl()), sessionTtl);
        ClientStamp stamp = client == null ? new ClientStamp("", "", "", "") : client;
        String raw = eval(redis, LoginSessionScripts.ISSUE, List.of(key(prefix(), "user", userId)),
                prefix(),
                Long.toString(now),
                Long.toString(sessionTtl),
                Long.toString(accessTtl),
                sessionId,
                userId,
                hash(accessToken),
                hash(refreshToken),
                cut(stamp.deviceId(), 128),
                cut(stamp.appVersion(), 32),
                cut(stamp.platform(), 16),
                cut(stamp.language(), 32));
        String[] parts = raw.split("\\|", -1);
        // 脚本没按约定返回 OK 和两个过期时间，不能把残缺结果签给客户端。
        if (parts.length < 3 || !"OK".equals(parts[0])) {
            throw unavailable();
        }
        // 只通知脚本实际替换的登录，不能重新读取已更新的用户索引。
        if (parts.length > 3) {
            notifyInvalidated(userId, parts[3]);
        }
        return issued(clock, accessToken, refreshToken, number(parts[1]), number(parts[2]), userId, sessionId);
    }

    /**
     * 校验 Access Token，并在需要时滑动续期会话和当前 Refresh Token。
     *
     * @param renew 本次是有效业务操作时为 true。刷新接口本身不传 true。
     * @return 8 位用户号
     */
    public String authenticate(String accessToken, boolean renew) {
        return authenticateSession(accessToken, renew).userId();
    }

    /**
     * 校验 Access Token，返回 8 位用户号和当前会话编号。WebSocket 握手用，不改签发规则。
     *
     * @param renew 本次是有效业务操作时为 true。心跳和握手传 false。
     * @return 8 位用户号和会话编号
     */
    public AuthenticatedSession authenticateSession(String accessToken, boolean renew) {
        // 形态不对的串不必进 Redis，避免把别的凭证当成 Access Token 去查。
        if (!acceptable(accessToken)) {
            throw new BizException(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED);
        }
        String tokenHash = hash(accessToken);
        if (!renew) {
            return LoginSessionReader.read(redis, prefix(), tokenHash, clock);
        }
        // 续期必须与校验原子执行，避免并发注销后恢复失效会话。
        return renewAccess(tokenHash);
    }

    /** 仅业务请求执行原子续期，WS 握手及跳过续期的路径只走只读查询。 */
    private AuthenticatedSession renewAccess(String tokenHash) {
        String raw = eval(redis, LoginSessionScripts.RENEW, List.of(key(prefix(), "access", tokenHash), key(prefix(), "revoked", tokenHash)),
                prefix(), Long.toString(now()), tokenHash, Long.toString(intervalMillis()),
                Long.toString(requiredMillis(token().getSessionTtl())));
        String status = status(raw);
        if ("OK".equals(status)) {
            String[] parts = raw.split("\\|", -1);
            // 成功时必须带会话编号和用户号，缺段说明脚本和 Java 约定坏了。
            if (parts.length < 3) {
                throw unavailable();
            }
            return new AuthenticatedSession(parts[2], parts[1]);
        }
        // 主动退出或被顶号要和普通过期区分，客户端才会清本地登录态。
        if ("REVOKED".equals(status)) {
            throw new BizException(ErrorCode.SESSION_REVOKED);
        }
        // 哈希对不上或已经过期，按凭证无效，不当成服务故障。
        if ("INVALID".equals(status)) {
            throw new BizException(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED);
        }
        throw unavailable();
    }

    /** 远端强退只支持账号粒度，调用前再次排除已发生的新登录。 */
    public boolean matchesCurrent(String userId, String expected) {
        return java.util.Objects.equals(expected, redis.<String>getBucket(key(prefix(), "user", userId)).get());
    }

    /**
     * 当前 APP 会话键前缀。在线状态校验当前登录会话时使用同一前缀。
     */
    public String redisPrefix() {
        return prefix();
    }

    /**
     * 用 Refresh Token 轮换一对新凭证。不延长会话，旧 Refresh Token 不能再签发另一对。
     */
    public Issued refresh(String refreshToken) {
        return refreshTokens.refresh(refreshToken, token(), prefix(), clock);
    }

    /**
     * 退出登录或强制下线。当前、宽限期内的 Access Token 和 Refresh Token 立即失效。
     */
    public void revoke(String userId) {
        revokeMatching(userId, "");
    }

    /** 仅退出本次认证的登录，旧请求不能撤销新设备。 */
    public boolean revokeCurrent(String userId, String sessionId) {
        return sessionId != null && !sessionId.isBlank() && revokeMatching(userId, sessionId);
    }

    /** 原子核对登录编号并撤销，仅在脚本成功后通知业务。 */
    private boolean revokeMatching(String userId, String expected) {
        String raw = eval(redis, LoginSessionScripts.REVOKE, List.of(key(prefix(), "user", userId)),
                prefix(), Long.toString(requiredMillis(token().getSessionTtl())), expected);
        if ("STALE".equals(raw)) {
            return false;
        }
        // 注销脚本没确认成功就不能告诉客户端已经退出。
        if (!"OK".equals(status(raw))) {
            throw unavailable();
        }
        if (raw.startsWith("OK|")) {
            notifyInvalidated(userId, raw.substring(3));
        }
        return true;
    }

    /** 登录已撤销或账号已不可用，按原登录编号通知业务模块。 */
    public void notifyInvalidated(String userId, String sessionId) {
        if (events != null && sessionId != null && !sessionId.isBlank()) {
            events.publishEvent(new Invalidated(userId, sessionId));
        }
    }

    /**
     * 失效登录的快照，禁止将会话编号写入日志。
     *
     * @author scx
     */
    public record Invalidated(/** 用户号。 */ String userId, /** 原登录编号。 */ String sessionId) {
        @Override
        public String toString() {
            return "Invalidated[userId=" + userId + "]";
        }
    }

    /**
     * 256 位随机数，Base64 URL 编码，不带填充。
     */
    public static String newToken(SecureRandom random) {
        return TokenCodec.newToken(random);
    }

    /**
     * 只接受 43 位 Base64 URL 字符，避免把别的凭证当成 Token。
     */
    public static boolean acceptable(String token) {
        return TokenCodec.acceptable(token);
    }

    /**
     * SHA-256，十六进制。日志里最多用前几位。
     */
    public static String hash(String token) {
        return TokenCodec.hash(token);
    }

    /** 读取 App 凭证配置。 */
    private VoiceProperties.Token token() {
        return properties.getSecurity().getToken();
    }

    /** 统一会话键前缀，保留隔离测试的覆盖方式。 */
    private String prefix() {
        String value = prefixOverride;
        // 测试可以覆盖前缀。没覆盖时用配置，避免测试键写进正式会话。
        if (value == null || value.isBlank()) {
            value = token().getRedisKeyPrefix();
        }
        if (value == null || value.isBlank()) {
            // 没配前缀时落到客户端会话，不能和后台 auth:admin: 混用。
            value = "auth:app:";
        }
        // 键拼接依赖末尾冒号，配置里漏写时补上。
        return value.endsWith(":") ? value : value + ":";
    }

    /** 以签发使用的同一时钟取得当前毫秒值。 */
    private long now() {
        return clock.millis();
    }

    private long intervalMillis() {
        return nonNegativeMillis(token().getRenewalInterval());
    }

    private static String cut(String value, int max) {
        // 设备信息缺失写成空串，脚本按固定段数切，不能省掉这一段。
        if (value == null) {
            return "";
        }
        String text = value.strip();
        return text.length() <= max ? text : text.substring(0, max);
    }

    /**
     * Access Token 校验通过后的账号和会话。
     *
     * @author scx
     */
    public record AuthenticatedSession(
            /** 8 位用户号。 */
            String userId,
            /** 当前登录会话编号。 */
            String sessionId
    ) {
    }

    /**
     * 一次签发或刷新得到的凭证。sessionExpiresAt 是会话到期的绝对时间，单位毫秒。
     *
     * @author scx
     */
    public record Issued(
            /** 访问凭证。 */
            String accessToken,
            /** 刷新凭证。 */
            String refreshToken,
            /** Access Token 剩余秒数。 */
            long expiresIn,
            /** 登录会话剩余秒数。 */
            long refreshExpiresIn,
            /** 登录会话到期时间，Unix 毫秒。 */
            long sessionExpiresAt,
            /** 8 位用户号。 */
            String userId,
            /** 会话编号。 */
            String sessionId
    ) {
    }
}
