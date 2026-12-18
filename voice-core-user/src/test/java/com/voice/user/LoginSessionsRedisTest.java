package com.voice.user;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.config.RedisConfig;
import com.voice.infrastructure.config.VoiceProperties;
import com.voice.user.dto.ClientStamp;
import com.voice.user.manager.LoginSessions;
import com.voice.user.manager.SessionManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.Mockito;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用独立前缀连真实 Redis。只删除本次测试写下的键。
 *
 * @author scx
 */
class LoginSessionsRedisTest {
    private static final String ACCOUNT_ID = "91000001";
    private static final ClientStamp CLIENT = new ClientStamp("device-it", "1.0.0", "IOS", "ar");
    private static final long START = 1_700_000_000_000L;

    private static RedissonClient redis;
    private static LoginSessions sessions;
    private static VoiceProperties properties;
    private static String base;
    private static String appPrefix;
    private static String adminPrefix;

    @BeforeAll
    static void connect() throws Exception {
        base = "auth:it:" + UUID.randomUUID() + ":";
        appPrefix = base + "app:";
        adminPrefix = base + "admin:";
        RedisEndpoint endpoint = RedisEndpoint.load();
        // 测试复用生产字符串编码，独立端口可通过 JVM 参数指定。
        RedisProperties connection = new RedisProperties();
        connection.setHost(endpoint.host());
        connection.setPort(endpoint.port());
        connection.setPassword(endpoint.password());
        redis = new RedisConfig().redissonClient(connection);
        properties = new VoiceProperties();
        properties.getAuth().setJwtSecret("test-token-cipher");
        sessions = new LoginSessions();
        ReflectionTestUtils.setField(sessions, "redis", redis);
        ReflectionTestUtils.setField(sessions, "properties", properties);
        sessions.init();
    }

    @AfterAll
    static void disconnect() {
        cleanup(base);
        if (redis != null) {
            redis.shutdown();
        }
    }

    @BeforeEach
    void reset() {
        ReflectionTestUtils.setField(sessions, "prefixOverride", appPrefix);
        ReflectionTestUtils.setField(sessions, "clock", Clock.systemUTC());
        durations(Duration.ofMinutes(10), Duration.ofDays(1), Duration.ofSeconds(120));
        properties.getSecurity().getToken().setRenewalInterval(Duration.ZERO);
        properties.getSecurity().getToken().setRefreshReplayDetection(true);
        properties.getSecurity().getToken().setRefreshIdempotencyTtl(Duration.ofSeconds(60));
        properties.getSecurity().getToken().setRefreshUsedTtl(Duration.ofHours(1));
        properties.getSecurity().getToken().setRefreshRateLimit(30);
        properties.getSecurity().getToken().setRefreshRateWindow(Duration.ofMinutes(1));
        cleanup(base);
    }

    /** 跨线程竞争时，未持锁的请求不能释放注册线程的设备锁。 */
    @Test
    void guestLockBelongsToRegistrationThread() throws Exception {
        SessionManager manager = new SessionManager();
        ReflectionTestUtils.setField(manager, "redis", redis);
        String device = "it-" + UUID.randomUUID();
        try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
            // 另一线程既不能执行写入，也不能释放当前注册请求的锁。
            Future<Boolean> registered = worker.submit(() -> manager.withGuestLock(device, () -> {
                var other = java.util.concurrent.CompletableFuture.supplyAsync(() ->
                        assertThrows(BizException.class, () -> manager.withGuestLock(device, () -> false)).errorCode());
                assertEquals(ErrorCode.BUSY, other.join());
                return redis.getLock("user:guest-lock:" + device).isHeldByCurrentThread();
            }));
            assertTrue(registered.get(5, TimeUnit.SECONDS));
            // 业务异常也必须释放锁，下一次注册仍能成功。
            assertThrows(IllegalStateException.class, () -> manager.withGuestLock(device, () -> {
                throw new IllegalStateException();
            }));
            assertTrue(worker.submit(() -> manager.withGuestLock(device, () -> true)).get(5, TimeUnit.SECONDS));
        }
    }

    @AfterEach
    void clear() {
        cleanup(base);
    }

    @Test
    void issuesOpaqueTokensAndStoresOnlyHashes() {
        durations(Duration.ofMinutes(30), Duration.ofDays(30), Duration.ofSeconds(120));
        at(START);
        LoginSessions.Issued issued = login();
        assertTrue(LoginSessions.acceptable(issued.accessToken()));
        assertTrue(LoginSessions.acceptable(issued.refreshToken()));
        assertNotEquals(issued.accessToken(), issued.refreshToken());
        assertEquals(1800, issued.expiresIn());
        assertEquals(2_592_000, issued.refreshExpiresIn());
        String accessHash = LoginSessions.hash(issued.accessToken());
        String refreshHash = LoginSessions.hash(issued.refreshToken());
        assertEquals(issued.sessionId(), redis.<String>getBucket(appPrefix + "access:" + accessHash).get());
        assertEquals(issued.sessionId(), redis.<String>getBucket(appPrefix + "refresh:" + refreshHash).get());
        assertNull(redis.<String>getBucket(appPrefix + "access:" + issued.accessToken()).get());
        assertEquals(accessHash, session(issued).get("currentAccessTokenHash"));
        assertFalse(session(issued).get("currentAccessTokenHash").toString().contains(issued.accessToken()));
        assertBetween(redis.getBucket(appPrefix + "access:" + accessHash).remainTimeToLive(), Duration.ofMinutes(29).toMillis(), Duration.ofMinutes(30).toMillis());
        assertBetween(redis.getBucket(appPrefix + "session:" + issued.sessionId()).remainTimeToLive(), Duration.ofDays(29).toMillis(), Duration.ofDays(30).toMillis());
        assertBetween(redis.getBucket(appPrefix + "refresh:" + refreshHash).remainTimeToLive(), Duration.ofDays(29).toMillis(), Duration.ofDays(30).toMillis());
    }

    @Test
    void accessTokenAuthenticatesWithoutRenewingWhenAsked() {
        at(START);
        LoginSessions.Issued issued = login();
        at(START + 5_000);
        assertEquals(ACCOUNT_ID, sessions.authenticate(issued.accessToken(), false));
        assertEquals(START, field(issued, "lastActiveTime"));
        assertEquals(START + Duration.ofDays(1).toMillis(), field(issued, "sessionExpiresAt"));
        assertEquals(String.valueOf(START), session(issued).get("lastRenewalTime"));
    }

    @Test
    void businessRequestSlidesSessionAndRefreshButNotAccess() {
        durations(Duration.ofMinutes(30), Duration.ofDays(30), Duration.ofSeconds(120));
        at(START);
        LoginSessions.Issued issued = login();
        at(START + 1_000);
        assertEquals(ACCOUNT_ID, sessions.authenticate(issued.accessToken(), true));
        assertEquals(START + 1_000 + Duration.ofDays(30).toMillis(), field(issued, "sessionExpiresAt"));
        assertEquals(START + Duration.ofMinutes(30).toMillis(), field(issued, "accessExpiresAt"));
        assertEquals(String.valueOf(START + 1_000), session(issued).get("lastRenewalTime"));
        assertEquals(String.valueOf(START + 1_000), session(issued).get("lastActiveTime"));
        long accessTtl = redis.getBucket(appPrefix + "access:" + LoginSessions.hash(issued.accessToken())).remainTimeToLive();
        long refreshTtl = redis.getBucket(appPrefix + "refresh:" + LoginSessions.hash(issued.refreshToken())).remainTimeToLive();
        assertTrue(accessTtl < Duration.ofMinutes(31).toMillis());
        assertTrue(refreshTtl > Duration.ofDays(29).toMillis());
    }

    @Test
    void redisTtlOfSessionAndRefreshResetTogether() throws Exception {
        durations(Duration.ofMinutes(2), Duration.ofSeconds(20), Duration.ofSeconds(120));
        LoginSessions.Issued issued = login();
        Thread.sleep(1500);
        long accessBefore = ttl(appPrefix + "access:" + LoginSessions.hash(issued.accessToken()));
        long sessionBefore = ttl(appPrefix + "session:" + issued.sessionId());
        long refreshBefore = ttl(appPrefix + "refresh:" + LoginSessions.hash(issued.refreshToken()));
        sessions.authenticate(issued.accessToken(), true);
        long accessAfter = ttl(appPrefix + "access:" + LoginSessions.hash(issued.accessToken()));
        long sessionAfter = ttl(appPrefix + "session:" + issued.sessionId());
        long refreshAfter = ttl(appPrefix + "refresh:" + LoginSessions.hash(issued.refreshToken()));
        assertTrue(accessAfter < accessBefore);
        assertTrue(sessionAfter > sessionBefore);
        assertTrue(refreshAfter > refreshBefore);
        assertTrue(Math.abs(sessionAfter - refreshAfter) < 1000);
    }

    @Test
    void idleForSessionTtlInvalidatesLogin() {
        durations(Duration.ofMinutes(30), Duration.ofDays(30), Duration.ofSeconds(120));
        at(START);
        LoginSessions.Issued issued = login();
        long sessionExp = field(issued, "sessionExpiresAt");
        at(START + Duration.ofDays(30).toMillis() + 1);
        assertCode(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED, () -> sessions.authenticate(issued.accessToken(), true));
        assertCode(ErrorCode.REFRESH_TOKEN_INVALID_OR_EXPIRED, () -> sessions.refresh(issued.refreshToken()));
        assertEquals(sessionExp, field(issued, "sessionExpiresAt"));
    }

    @Test
    void refreshRotatesTokensWithoutExtendingTheSession() {
        durations(Duration.ofMinutes(30), Duration.ofDays(30), Duration.ofSeconds(120));
        at(START);
        LoginSessions.Issued issued = login();
        at(START + Duration.ofDays(1).toMillis());
        LoginSessions.Issued refreshed = sessions.refresh(issued.refreshToken());
        assertEquals(issued.sessionId(), refreshed.sessionId());
        assertNotEquals(issued.accessToken(), refreshed.accessToken());
        assertNotEquals(issued.refreshToken(), refreshed.refreshToken());
        assertEquals(1800, refreshed.expiresIn());
        assertEquals(29 * 24 * 3600L, refreshed.refreshExpiresIn());
        assertEquals(START + Duration.ofDays(30).toMillis(), field(issued, "sessionExpiresAt"));
        assertEquals(String.valueOf(START), session(issued).get("lastRenewalTime"));
        assertEquals(String.valueOf(START + Duration.ofDays(1).toMillis()), session(issued).get("lastRefreshTime"));
        assertNull(redis.<String>getBucket(appPrefix + "refresh:" + LoginSessions.hash(issued.refreshToken())).get());
        long refreshTtl = ttl(appPrefix + "refresh:" + LoginSessions.hash(refreshed.refreshToken()));
        assertTrue(refreshTtl < Duration.ofDays(30).toMillis() - Duration.ofHours(12).toMillis());
        assertTrue(refreshTtl > Duration.ofDays(28).toMillis());
    }

    @Test
    void previousAccessStaysValidForTheGracePeriod() {
        durations(Duration.ofMinutes(10), Duration.ofDays(1), Duration.ofSeconds(120));
        at(START);
        LoginSessions.Issued issued = login();
        at(START + 5_000);
        LoginSessions.Issued refreshed = sessions.refresh(issued.refreshToken());
        assertEquals(START + 5_000 + 120_000, field(issued, "previousAccessExpiresAt"));
        at(START + 5_000 + 119_000);
        assertEquals(ACCOUNT_ID, sessions.authenticate(issued.accessToken(), false));
        assertEquals(ACCOUNT_ID, sessions.authenticate(refreshed.accessToken(), false));
        at(START + 5_000 + 121_000);
        assertCode(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED, () -> sessions.authenticate(issued.accessToken(), true));
        assertEquals(ACCOUNT_ID, sessions.authenticate(refreshed.accessToken(), false));
        long previousTtl = ttl(appPrefix + "access:" + LoginSessions.hash(issued.accessToken()));
        assertTrue(previousTtl > 0 && previousTtl <= 120_000);
    }

    @Test
    void graceKeepsTheShorterRemainingLifetime() {
        durations(Duration.ofSeconds(40), Duration.ofDays(1), Duration.ofSeconds(120));
        at(START);
        LoginSessions.Issued issued = login();
        at(START + 10_000);
        sessions.refresh(issued.refreshToken());
        assertEquals(START + 40_000, field(issued, "previousAccessExpiresAt"));
        at(START + 39_000);
        assertEquals(ACCOUNT_ID, sessions.authenticate(issued.accessToken(), true));
        assertEquals(START + 40_000, field(issued, "previousAccessExpiresAt"));
        assertEquals(START + 39_000 + Duration.ofDays(1).toMillis(), field(issued, "sessionExpiresAt"));
        at(START + 41_000);
        assertCode(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED, () -> sessions.authenticate(issued.accessToken(), false));
    }

    @Test
    void expiredAccessIsNotReactivated() {
        durations(Duration.ofSeconds(40), Duration.ofDays(1), Duration.ofSeconds(120));
        at(START);
        LoginSessions.Issued issued = login();
        at(START + 41_000);
        assertCode(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED, () -> sessions.authenticate(issued.accessToken(), false));
        LoginSessions.Issued refreshed = sessions.refresh(issued.refreshToken());
        assertEquals("", session(issued).get("previousAccessTokenHash"));
        assertNotEquals(LoginSessions.hash(issued.accessToken()), session(issued).get("currentAccessTokenHash"));
        assertCode(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED, () -> sessions.authenticate(issued.accessToken(), false));
        assertEquals(ACCOUNT_ID, sessions.authenticate(refreshed.accessToken(), false));
    }

    @Test
    void oldRefreshCannotMintAnotherPair() {
        at(START);
        LoginSessions.Issued issued = login();
        LoginSessions.Issued first = sessions.refresh(issued.refreshToken());
        LoginSessions.Issued retry = sessions.refresh(issued.refreshToken());
        assertEquals(first.accessToken(), retry.accessToken());
        assertEquals(first.refreshToken(), retry.refreshToken());
        assertEquals(LoginSessions.hash(first.accessToken()), session(issued).get("currentAccessTokenHash"));
        assertNull(redis.<String>getBucket(appPrefix + "refresh:" + LoginSessions.hash(issued.refreshToken())).get());
        String used = redis.<String>getBucket(appPrefix + "refresh-used:" + LoginSessions.hash(issued.refreshToken())).get();
        assertNotNull(used);
        assertFalse(used.contains(first.accessToken()));
        assertFalse(used.contains(first.refreshToken()));
    }

    @Test
    void onlyOnePreviousAccessSurvivesTheNextRotation() {
        at(START);
        LoginSessions.Issued issued = login();
        LoginSessions.Issued second = sessions.refresh(issued.refreshToken());
        at(START + 1_000);
        LoginSessions.Issued third = sessions.refresh(second.refreshToken());
        assertEquals(LoginSessions.hash(second.accessToken()), session(issued).get("previousAccessTokenHash"));
        assertEquals(LoginSessions.hash(third.accessToken()), session(issued).get("currentAccessTokenHash"));
        assertNull(redis.<String>getBucket(appPrefix + "access:" + LoginSessions.hash(issued.accessToken())).get());
        assertCode(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED, () -> sessions.authenticate(issued.accessToken(), false));
        assertEquals(ACCOUNT_ID, sessions.authenticate(second.accessToken(), false));
        assertEquals(ACCOUNT_ID, sessions.authenticate(third.accessToken(), false));
    }

    /** 同一会话连续轮换后，迟到的重试不得把过时凭证和新期限返回客户端。 */
    @Test
    void lateRetryCannotOverwriteNewerRotation() {
        at(START);
        var first = login();
        var second = sessions.refresh(first.refreshToken());
        at(START + 1_000);
        var third = sessions.refresh(second.refreshToken());
        assertCode(ErrorCode.REFRESH_SUPERSEDED, () -> sessions.refresh(first.refreshToken()));
        assertEquals(ACCOUNT_ID, sessions.authenticate(third.accessToken(), false));
        assertEquals(third.refreshToken(), sessions.refresh(second.refreshToken()).refreshToken());
        assertEquals(ACCOUNT_ID, sessions.refresh(third.refreshToken()).userId());
    }

    @Test
    void replayAfterTheRetryWindowRevokesTheSession() {
        at(START);
        LoginSessions.Issued issued = login();
        LoginSessions.Issued refreshed = sessions.refresh(issued.refreshToken());
        at(START + 61_000);
        assertCode(ErrorCode.REFRESH_TOKEN_REUSED, () -> sessions.refresh(issued.refreshToken()));
        assertFalse(redis.getBucket(appPrefix + "session:" + issued.sessionId()).isExists());
        assertCode(ErrorCode.SESSION_REVOKED, () -> sessions.authenticate(refreshed.accessToken(), false));
    }

    @Test
    void lostRefreshResponseCanBeRetriedOnceInsideTheWindow() {
        at(START);
        LoginSessions.Issued issued = login();
        LoginSessions.Issued first = sessions.refresh(issued.refreshToken());
        at(START + 1_000);
        LoginSessions.Issued retry = sessions.refresh(issued.refreshToken());
        assertEquals(first.accessToken(), retry.accessToken());
        assertEquals(first.refreshToken(), retry.refreshToken());
        assertEquals(ACCOUNT_ID, sessions.authenticate(first.accessToken(), false));
        assertEquals(START + Duration.ofDays(1).toMillis(), field(issued, "sessionExpiresAt"));
    }

    @Test
    void logoutRevokesCurrentAndPreviousTokensImmediately() {
        at(START);
        LoginSessions.Issued issued = login();
        LoginSessions.Issued refreshed = sessions.refresh(issued.refreshToken());
        sessions.revoke(ACCOUNT_ID);
        assertCode(ErrorCode.SESSION_REVOKED, () -> sessions.authenticate(issued.accessToken(), false));
        assertCode(ErrorCode.SESSION_REVOKED, () -> sessions.authenticate(refreshed.accessToken(), false));
        assertCode(ErrorCode.SESSION_REVOKED, () -> sessions.refresh(refreshed.refreshToken()));
        assertCode(ErrorCode.REFRESH_TOKEN_INVALID_OR_EXPIRED, () -> sessions.refresh(issued.refreshToken()));
        assertFalse(redis.getBucket(appPrefix + "session:" + issued.sessionId()).isExists());
    }

    @Test
    void concurrentRefreshKeepsASingleTokenPair() throws Exception {
        LoginSessions.Issued issued = login();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Future<LoginSessions.Issued>> tasks = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                tasks.add(pool.submit(() -> {
                    barrier.await();
                    return sessions.refresh(issued.refreshToken());
                }));
            }
            String access = null;
            String refresh = null;
            for (Future<LoginSessions.Issued> task : tasks) {
                LoginSessions.Issued result = task.get(15, TimeUnit.SECONDS);
                if (access == null) {
                    access = result.accessToken();
                    refresh = result.refreshToken();
                } else {
                    assertEquals(access, result.accessToken());
                    assertEquals(refresh, result.refreshToken());
                }
            }
            assertEquals(LoginSessions.hash(access), session(issued).get("currentAccessTokenHash"));
            assertEquals(LoginSessions.hash(refresh), session(issued).get("currentRefreshTokenHash"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void refreshIsRateLimitedWithoutDroppingTheCurrentSession() {
        properties.getSecurity().getToken().setRefreshRateLimit(2);
        LoginSessions.Issued issued = login();
        LoginSessions.Issued second = sessions.refresh(issued.refreshToken());
        LoginSessions.Issued third = sessions.refresh(second.refreshToken());
        assertCode(ErrorCode.TOO_MANY_REQUESTS, () -> sessions.refresh(third.refreshToken()));
        assertEquals(ACCOUNT_ID, sessions.authenticate(third.accessToken(), false));
        assertEquals(issued.sessionId(), redis.<String>getBucket(appPrefix + "user:" + ACCOUNT_ID).get());
    }

    @Test
    void concurrentRefreshAndLogoutLeaveNoSession() throws Exception {
        LoginSessions.Issued issued = login();
        race(() -> sessions.refresh(issued.refreshToken()), () -> sessions.revoke(ACCOUNT_ID));
        assertFalse(redis.getBucket(appPrefix + "session:" + issued.sessionId()).isExists());
        assertFalse(redis.getBucket(appPrefix + "user:" + ACCOUNT_ID).isExists());
        assertThrows(BizException.class, () -> sessions.authenticate(issued.accessToken(), true));
        assertThrows(BizException.class, () -> sessions.refresh(issued.refreshToken()));
    }

    @Test
    void concurrentRenewAndLogoutLeaveNoSession() throws Exception {
        LoginSessions.Issued issued = login();
        race(() -> sessions.authenticate(issued.accessToken(), true), () -> sessions.revoke(ACCOUNT_ID));
        assertFalse(redis.getBucket(appPrefix + "session:" + issued.sessionId()).isExists());
        assertThrows(BizException.class, () -> sessions.authenticate(issued.accessToken(), true));
    }

    @Test
    void redisOutageDoesNotLookLikeAnExpiredToken() {
        RedissonClient template = Mockito.mock(RedissonClient.class);
        Mockito.when(template.getScript()).thenThrow(new RedisException("down"));
        LoginSessions offline = new LoginSessions();
        ReflectionTestUtils.setField(offline, "redis", template);
        ReflectionTestUtils.setField(offline, "properties", properties);
        ReflectionTestUtils.setField(offline, "prefixOverride", appPrefix);
        offline.init();
        BizException ex = assertThrows(BizException.class, () -> offline.issue(ACCOUNT_ID, CLIENT));
        assertEquals(ErrorCode.AUTH_SERVICE_UNAVAILABLE, ex.errorCode());
    }

    @Test
    void appTokensAreRejectedByTheAdminPrefix() {
        LoginSessions.Issued issued = login();
        ReflectionTestUtils.setField(sessions, "prefixOverride", adminPrefix);
        assertCode(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED, () -> sessions.authenticate(issued.accessToken(), true));
        assertCode(ErrorCode.REFRESH_TOKEN_INVALID_OR_EXPIRED, () -> sessions.refresh(issued.refreshToken()));
        ReflectionTestUtils.setField(sessions, "prefixOverride", appPrefix);
        assertEquals(ACCOUNT_ID, sessions.authenticate(issued.accessToken(), false));
    }

    @Test
    void accessAndRefreshCannotBeSwapped() {
        LoginSessions.Issued issued = login();
        assertCode(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED, () -> sessions.authenticate(issued.refreshToken(), false));
        assertCode(ErrorCode.REFRESH_TOKEN_INVALID_OR_EXPIRED, () -> sessions.refresh(issued.accessToken()));
    }

    @Test
    void renewalIntervalThrottlesSessionExtension() {
        durations(Duration.ofHours(2), Duration.ofDays(1), Duration.ofSeconds(120));
        properties.getSecurity().getToken().setRenewalInterval(Duration.ofHours(1));
        at(START);
        LoginSessions.Issued issued = login();
        at(START + 1_000);
        sessions.authenticate(issued.accessToken(), true);
        assertEquals(START + Duration.ofDays(1).toMillis(), field(issued, "sessionExpiresAt"));
        assertEquals(String.valueOf(START), session(issued).get("lastActiveTime"));
        at(START + Duration.ofHours(1).toMillis());
        sessions.authenticate(issued.accessToken(), true);
        assertEquals(START + Duration.ofHours(1).toMillis() + Duration.ofDays(1).toMillis(), field(issued, "sessionExpiresAt"));
    }

    @Test
    void newLoginDropsThePreviousDevice() {
        LoginSessions.Issued first = login();
        LoginSessions.Issued second = login();
        assertCode(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED, () -> sessions.authenticate(first.accessToken(), false));
        assertEquals(ACCOUNT_ID, sessions.authenticate(second.accessToken(), false));
    }

    @Test
    void authenticateSessionReturnsAccountAndSessionId() {
        LoginSessions.Issued issued = login();
        LoginSessions.AuthenticatedSession authed = sessions.authenticateSession(issued.accessToken(), false);
        assertEquals(ACCOUNT_ID, authed.userId());
        assertEquals(issued.sessionId(), authed.sessionId());
        assertEquals(ACCOUNT_ID, sessions.authenticate(issued.accessToken(), false));
    }

    private static LoginSessions.Issued login() {
        return sessions.issue(ACCOUNT_ID, CLIENT);
    }

    private static void durations(Duration access, Duration session, Duration grace) {
        VoiceProperties.Token token = properties.getSecurity().getToken();
        token.setAccessTokenTtl(access);
        token.setRefreshTokenTtl(session);
        token.setSessionTtl(session);
        token.setAccessTokenGracePeriod(grace);
    }

    private static void at(long epochMs) {
        ReflectionTestUtils.setField(sessions, "clock", Clock.fixed(Instant.ofEpochMilli(epochMs), ZoneOffset.UTC));
    }

    private static Map<Object, Object> session(LoginSessions.Issued issued) {
        return redis.getMap(appPrefix + "session:" + issued.sessionId()).readAllMap();
    }

    private static long field(LoginSessions.Issued issued, String name) {
        Object value = session(issued).get(name);
        assertNotNull(value);
        return Long.parseLong(value.toString());
    }

    private static long ttl(String key) {
        Long value = redis.getBucket(key).remainTimeToLive();
        assertNotNull(value);
        return value;
    }

    private static void assertBetween(Long value, long min, long max) {
        assertNotNull(value);
        assertTrue(value >= min && value <= max, value + " not in " + min + ".." + max);
    }

    private static void assertCode(ErrorCode code, Executable action) {
        BizException ex = assertThrows(BizException.class, action);
        assertEquals(code, ex.errorCode());
    }

    private static void race(Runnable first, Runnable second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try {
            Future<?> left = pool.submit(ready(barrier, first, failure));
            Future<?> right = pool.submit(ready(barrier, second, failure));
            left.get(15, TimeUnit.SECONDS);
            right.get(15, TimeUnit.SECONDS);
            assertNull(failure.get());
        } finally {
            pool.shutdownNow();
        }
    }

    private static Runnable ready(CyclicBarrier barrier, Runnable action, AtomicReference<Throwable> failure) {
        return () -> {
            try {
                barrier.await();
                action.run();
            } catch (BizException ex) {
                // 并发下任一顺序都要留下不可用的会话，业务异常在这里是预期结果。
            } catch (Exception ex) {
                failure.set(ex);
            }
        };
    }

    private static void cleanup(String prefix) {
        if (redis == null || prefix == null || !prefix.startsWith("auth:it:")) {
            return;
        }
        // 仅在测试中扫描本次随机前缀，不清理共享库的其他键。
        redis.getKeys().getKeysByPattern(prefix + "*").forEach(key -> redis.getKeys().delete(key));
    }

    /**
     * 测试连接地址。指定本机端口时不读取远端配置。
     *
     * @author scx
     */
    private record RedisEndpoint(String host, int port, String password) {
        private static RedisEndpoint load() throws Exception {
            String localPort = System.getProperty("voice.test.redis.port");
            if (localPort != null) {
                return new RedisEndpoint("127.0.0.1", Integer.parseInt(localPort), "");
            }
            Path path = Path.of("src", "test", "resources", "voice-profile-local.yml");
            if (!Files.exists(path)) {
                path = Path.of("voice-core-user", "src", "test", "resources", "voice-profile-local.yml");
            }
            String yaml = Files.readString(path);
            int redisAt = yaml.indexOf("redis:");
            if (redisAt < 0) {
                throw new IllegalStateException("redis 配置不存在");
            }
            String block = yaml.substring(redisAt);
            return new RedisEndpoint(resolve(value(block, "host")), Integer.parseInt(resolve(value(block, "port"))), resolve(value(block, "password")));
        }

        private static String value(String block, String name) {
            int start = block.indexOf(name + ":");
            if (start < 0) {
                throw new IllegalStateException("缺少 redis " + name);
            }
            int line = block.indexOf('\n', start);
            String raw = (line < 0 ? block.substring(start) : block.substring(start, line)).substring(name.length() + 1).trim();
            if (raw.startsWith("\"") && raw.endsWith("\"") && raw.length() >= 2) {
                raw = raw.substring(1, raw.length() - 1);
            }
            return raw;
        }

        private static String resolve(String raw) {
            if (raw.startsWith("${") && raw.endsWith("}")) {
                String body = raw.substring(2, raw.length() - 1);
                int colon = body.indexOf(':');
                String env = colon < 0 ? body : body.substring(0, colon);
                String fallback = colon < 0 ? "" : body.substring(colon + 1);
                String value = System.getenv(env);
                return value == null || value.isBlank() ? fallback : value;
            }
            return raw;
        }
    }
}
