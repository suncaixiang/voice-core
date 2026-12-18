package com.voice.user.manager;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.security.TokenCodec;
import com.voice.infrastructure.config.VoiceProperties;
import com.voice.infrastructure.redis.RedisScripts;
import com.voice.user.dto.ClientStamp;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * 不透明 Access Token 和 Refresh Token。Redis 只存 SHA-256，原始凭证只在当次响应里返回。
 *
 * @author scx
 */
@Component
public class LoginSessions {
    private static final Logger log = LoggerFactory.getLogger(LoginSessions.class);
    private static final Base64.Encoder CIPHER_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder CIPHER_DECODER = Base64.getUrlDecoder();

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
    private byte[] cipherKey;

    /**
     * 准备刷新重试缓存的加密密钥，并核对会话有效期。
     */
    @PostConstruct
    public void init() {
        cipherKey = cipherKey();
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
        String raw = eval(LoginSessionScripts.ISSUE, List.of(key("user", userId)),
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
        return issued(accessToken, refreshToken, number(parts[1]), number(parts[2]), userId, sessionId);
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
        String raw = eval(LoginSessionScripts.RENEW, List.of(key("access", tokenHash), key("revoked", tokenHash)),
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
        return java.util.Objects.equals(expected, redis.<String>getBucket(key("user", userId)).get());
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
        // 形态不对的 Refresh Token 不进 Redis，也不占用轮换次数。
        if (!acceptable(refreshToken)) {
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID_OR_EXPIRED);
        }
        String accessToken = newToken(random);
        String nextRefresh = newToken(random);
        String oldHash = hash(refreshToken);
        String cipher = encrypt(accessToken, nextRefresh);
        VoiceProperties.Token config = token();
        String raw = eval(LoginSessionScripts.REFRESH, List.of(key("refresh", oldHash), key("refresh-used", oldHash), key("revoked-refresh", oldHash)),
                prefix(),
                Long.toString(now()),
                oldHash,
                hash(accessToken),
                hash(nextRefresh),
                cipher,
                Long.toString(requiredMillis(config.getAccessTokenTtl())),
                Long.toString(requiredMillis(config.getAccessTokenGracePeriod())),
                Long.toString(requiredMillis(config.getRefreshUsedTtl())),
                Long.toString(nonNegativeMillis(config.getRefreshIdempotencyTtl())),
                config.isRefreshReplayDetection() ? "1" : "0",
                Integer.toString(Math.max(1, config.getRefreshRateLimit())),
                Long.toString(requiredMillis(config.getRefreshRateWindow())),
                Long.toString(requiredMillis(config.getSessionTtl())));
        return fromRefresh(raw, accessToken, nextRefresh, oldHash);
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
        String raw = eval(LoginSessionScripts.REVOKE, List.of(key("user", userId)),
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

    private Issued fromRefresh(String raw, String accessToken, String refreshToken, String oldHash) {
        String status = status(raw);
        if ("OK".equals(status)) {
            String[] parts = raw.split("\\|", -1);
            // 新签发必须带回两个过期时间、用户号和会话编号。
            if (parts.length < 5) {
                throw unavailable();
            }
            return issued(accessToken, refreshToken, number(parts[1]), number(parts[2]), parts[3], parts[4]);
        }
        if ("IDEMPOTENT".equals(status)) {
            return retryResult(raw);
        }
        // 超过重试窗口再拿旧 Refresh Token，按重放而不是再签一对。
        if ("REUSED".equals(status)) {
            return reused(oldHash);
        }
        // 会话已经退出或被顶掉，刷新不能把人拉回来。
        if ("REVOKED".equals(status)) {
            throw new BizException(ErrorCode.SESSION_REVOKED);
        }
        // 刷新太频繁单独限流，不和凭证无效混成同一个错误。
        if ("RATE".equals(status)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
        // 哈希对不上或已过期，按凭证无效。
        if ("INVALID".equals(status)) {
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID_OR_EXPIRED);
        }
        throw unavailable();
    }

    /** 缓存中的刷新凭证必须仍属于脚本读取到的当前轮换，防止迟到响应覆盖新凭证。 */
    private Issued retryResult(String raw) {
        String[] parts = raw.split("\\|", 5);
        if (parts.length != 5) {
            throw unavailable();
        }
        String[] pair = decrypt(parts[4]);
        // 只核对摘要，不在日志中输出令牌，也不撤销后续轮换产生的有效会话。
        if (!hash(pair[1]).equals(parts[3])) {
            throw new BizException(ErrorCode.REFRESH_SUPERSEDED);
        }
        return issued(pair[0], pair[1], number(parts[1]), number(parts[2]), "", "");
    }

    private Issued reused(String oldHash) {
        // 超过重试窗口再次拿旧 Refresh Token，按重放处理，不当作网络重试。
        log.warn("refresh token replay hashPrefix={}", oldHash.substring(0, 8));
        throw new BizException(ErrorCode.REFRESH_TOKEN_REUSED);
    }

    private Issued issued(String accessToken, String refreshToken, long accessExp, long sessionExp, String userId, String sessionId) {
        return new Issued(accessToken, refreshToken, secondsLeft(accessExp), secondsLeft(sessionExp), sessionExp, userId, sessionId);
    }

    private long secondsLeft(long expiresAt) {
        long left = expiresAt - now();
        // 已经到期时剩余秒数是 0，客户端应立刻刷新或重新登录。
        if (left <= 0) {
            return 0;
        }
        long seconds = left / 1000;
        // 不足一秒仍给 1，避免客户端把还没到期的凭证当成已经过期。
        return seconds == 0 ? 1 : seconds;
    }

    private String encrypt(String accessToken, String refreshToken) {
        try {
            byte[] iv = new byte[12];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cipherKey, "AES"), new GCMParameterSpec(128, iv));
            byte[] body = cipher.doFinal((accessToken + "\n" + refreshToken).getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[iv.length + body.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(body, 0, packed, iv.length, body.length);
            return CIPHER_ENCODER.encodeToString(packed);
        } catch (java.security.GeneralSecurityException ex) {
            // 封不上重试载荷就无法做幂等刷新，按服务不可用，不把明文令牌落进 Redis。
            log.error("refresh retry payload cannot be sealed");
            throw unavailable();
        }
    }

    private String[] decrypt(String cipherText) {
        try {
            byte[] packed = CIPHER_DECODER.decode(cipherText);
            // 密文至少要有 12 字节 IV，更短说明不是本服务封的。
            if (packed.length <= 12) {
                throw new IllegalArgumentException("short");
            }
            byte[] iv = new byte[12];
            System.arraycopy(packed, 0, iv, 0, 12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(cipherKey, "AES"), new GCMParameterSpec(128, iv));
            String plain = new String(cipher.doFinal(packed, 12, packed.length - 12), StandardCharsets.UTF_8);
            int splitAt = plain.indexOf('\n');
            // 明文必须是 Access 和 Refresh 两段，缺一段就不能当幂等结果返回。
            if (splitAt <= 0 || splitAt >= plain.length() - 1) {
                throw new IllegalArgumentException("shape");
            }
            String accessToken = plain.substring(0, splitAt);
            String refreshToken = plain.substring(splitAt + 1);
            // 解出来的串也要符合 Token 形态，防止把损坏的明文签出去。
            if (!acceptable(accessToken) || !acceptable(refreshToken)) {
                throw new IllegalArgumentException("token");
            }
            return new String[]{accessToken, refreshToken};
        } catch (RuntimeException | java.security.GeneralSecurityException ex) {
            // 解不开就当这次刷新无效，不能把损坏的密文再签成新凭证。
            log.warn("refresh retry payload cannot be recovered");
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID_OR_EXPIRED);
        }
    }

    private byte[] cipherKey() {
        String secret = properties.getAuth().getJwtSecret();
        byte[] material;
        if (secret == null || secret.isBlank()) {
            // 没配密钥时用进程内随机数，重启后旧的重试密文自然解不开。
            material = new byte[32];
            random.nextBytes(material);
        } else {
            material = secret.getBytes(StandardCharsets.UTF_8);
        }
        try {
            return MessageDigest.getInstance("SHA-256").digest(material);
        } catch (java.security.NoSuchAlgorithmException ex) {
            // SHA-256 缺失是运行环境坏了，不能退化成明文密钥。
            throw new IllegalStateException(ex);
        }
    }

    private String eval(String script, List<String> keys, String... args) {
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
            log.error("auth redis failed", ex);
            throw unavailable();
        }
    }

    private static String status(String raw) {
        int cut = raw.indexOf('|');
        return cut < 0 ? raw : raw.substring(0, cut);
    }

    private static BizException unavailable() {
        return new BizException(ErrorCode.AUTH_SERVICE_UNAVAILABLE);
    }

    private VoiceProperties.Token token() {
        return properties.getSecurity().getToken();
    }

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

    private String key(String kind, String id) {
        return prefix() + kind + ":" + id;
    }

    private long now() {
        return clock.millis();
    }

    private static long requiredMillis(Duration duration) {
        // 有效期没配或配成 0，签发出来的凭证会立刻失效，直接拒绝启动这条路径。
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw new BizException(ErrorCode.INTERNAL, "登录凭证有效期未配置");
        }
        return duration.toMillis();
    }

    private static long nonNegativeMillis(Duration duration) {
        // 幂等窗口可以关。没配或配成负数时按 0，不把负 TTL 写进 Redis。
        if (duration == null || duration.isNegative()) {
            return 0;
        }
        return duration.toMillis();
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

    private static long number(String raw) {
        try {
            return Long.parseLong(raw);
        } catch (RuntimeException ex) {
            // 过期时间不是数字说明脚本返回坏了，按服务不可用而不是凭证无效。
            throw unavailable();
        }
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
