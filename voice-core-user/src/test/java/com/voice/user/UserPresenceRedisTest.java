package com.voice.user;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.config.RedisConfig;
import com.voice.infrastructure.config.VoiceProperties;
import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dto.ClientStamp;
import com.voice.user.manager.LoginSessions;
import com.voice.user.manager.PresenceStore;
import com.voice.user.model.PresenceConnectResult;
import com.voice.user.model.PresenceDisconnectResult;
import com.voice.user.model.PresenceHeartbeatResult;
import com.voice.user.model.PresenceKickNotice;
import com.voice.user.service.impl.UserPresenceServiceImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 用独立前缀连真实 Redis。只删除本次测试写下的键。
 *
 * @author scx
 */
class UserPresenceRedisTest {
    private static final String ACCOUNT_ID = "91000011";
    private static final String OTHER_ID = "91000012";
    private static final ClientStamp CLIENT = new ClientStamp("device-presence", "1.0.0", "IOS", "ar");

    private static RedissonClient redis;
    private static LoginSessions sessions;
    private static UserPresenceServiceImpl presence;
    private static VoiceProperties properties;
    private static String authBase;
    private static String appPrefix;
    private static String presencePrefix;

    @BeforeAll
    static void connect() throws Exception {
        authBase = "auth:it:" + UUID.randomUUID() + ":";
        appPrefix = authBase + "app:";
        presencePrefix = "{presence:it:" + UUID.randomUUID() + "}:";
        RedisEndpoint endpoint = RedisEndpoint.load();
        // 测试复用生产字符串编码，独立端口可通过 JVM 参数指定。
        RedisProperties connection = new RedisProperties();
        connection.setHost(endpoint.host());
        connection.setPort(endpoint.port());
        connection.setPassword(endpoint.password());
        redis = new RedisConfig().redissonClient(connection);
        properties = new VoiceProperties();
        properties.getAuth().setJwtSecret("test-token-cipher");
        properties.getPresence().setRedisKeyPrefix(presencePrefix);
        properties.getPresence().setConnectionTtl(Duration.ofSeconds(90));
        properties.getPresence().setOnlineScanLimit(10000);
        sessions = new LoginSessions();
        ReflectionTestUtils.setField(sessions, "redis", redis);
        ReflectionTestUtils.setField(sessions, "properties", properties);
        sessions.init();
        presence = presenceService();
    }

    @AfterAll
    static void disconnect() {
        cleanup(authBase);
        cleanup(presencePrefix);
        if (redis != null) {
            redis.shutdown();
        }
    }

    @BeforeEach
    void reset() {
        ReflectionTestUtils.setField(sessions, "prefixOverride", appPrefix);
        properties.getPresence().setRedisKeyPrefix(presencePrefix);
        properties.getPresence().setConnectionTtl(Duration.ofSeconds(90));
        cleanup(authBase);
        cleanup(presencePrefix);
    }

    @AfterEach
    void clear() {
        cleanup(authBase);
        cleanup(presencePrefix);
    }

    @Test
    void connectMakesUserOnline() {
        LoginSessions.Issued issued = login();
        PresenceConnectResult connected = presence.connect(ACCOUNT_ID, issued.sessionId(), "instance-a");
        assertTrue(connected.becameOnline());
        assertTrue(presence.isOnline(ACCOUNT_ID));
        assertEquals(1L, presence.countOnlineUsers());
        assertEquals(List.of(ACCOUNT_ID), presence.listOnlineUserIds(0, 10));
    }

    /** 同账号心跳、重叠连接和前一页用户离线都不改变下一页的起点。 */
    @Test
    void recentOrderIsStableUntilLastConnectionLeaves() {
        var store = new PresenceStore(redis, properties, sessions);
        var first = login();
        var connected = presence.connect(ACCOUNT_ID, first.sessionId(), "a");
        var other = sessions.issue(OTHER_ID, CLIENT);
        var latest = presence.connect(OTHER_ID, other.sessionId(), "b");
        var rows = store.recentOnline(null, 10);
        assertEquals(List.of(OTHER_ID, ACCOUNT_ID), rows.stream().map(PresenceStore.OnlineEntry::userId).toList());
        // 先续期再重连，老连接关闭不能把其余连接挪到首位或移除。
        presence.heartbeat(ACCOUNT_ID, first.sessionId(), connected.connectionId());
        var extra = presence.connect(ACCOUNT_ID, first.sessionId(), "c");
        presence.disconnect(ACCOUNT_ID, first.sessionId(), connected.connectionId());
        assertEquals(rows, store.recentOnline(null, 10));
        presence.disconnect(OTHER_ID, other.sessionId(), latest.connectionId());
        assertEquals(List.of(rows.getLast()), store.recentOnline(rows.getFirst().sequence(), 10));
        presence.disconnect(ACCOUNT_ID, first.sessionId(), extra.connectionId());
        assertTrue(store.recentOnline(null, 10).isEmpty());
        // 全部连接断开后再次上线，旧游标不能读到重新上线的同一用户。
        presence.connect(ACCOUNT_ID, first.sessionId(), "d");
        assertTrue(store.recentOnline(null, 1).getFirst().sequence() > rows.getFirst().sequence());
        assertTrue(store.recentOnline(rows.getFirst().sequence(), 10).isEmpty());
    }

    /** 升级前已经建立的连接可以补齐排序位置，过期心跳不能恢复位置。 */
    @Test
    void heartbeatRestoresMissingOrderOnlyForAnActiveSession() {
        var store = new PresenceStore(redis, properties, sessions);
        var issued = login();
        var connected = presence.connect(ACCOUNT_ID, issued.sessionId(), "a");
        redis.getKeys().delete(presencePrefix + "order");
        assertTrue(store.recentOnline(null, 1).isEmpty());
        presence.heartbeat(ACCOUNT_ID, issued.sessionId(), connected.connectionId());
        assertEquals(ACCOUNT_ID, store.recentOnline(null, 1).getFirst().userId());
        sessions.revoke(ACCOUNT_ID);
        presence.invalidateByLogout(ACCOUNT_ID);
        assertFalse(presence.heartbeat(ACCOUNT_ID, issued.sessionId(), connected.connectionId()).accepted());
        assertTrue(store.recentOnline(null, 1).isEmpty());
    }

    @Test
    void heartbeatExtendsConnection() throws Exception {
        LoginSessions.Issued issued = login();
        PresenceConnectResult connected = presence.connect(ACCOUNT_ID, issued.sessionId(), "instance-a");
        Thread.sleep(200);
        PresenceHeartbeatResult beat = presence.heartbeat(ACCOUNT_ID, issued.sessionId(), connected.connectionId());
        assertTrue(beat.accepted());
        assertFalse(beat.roomJoined());
        assertTrue(beat.expireAt() >= connected.expireAt());
        assertTrue(presence.isOnline(ACCOUNT_ID));
    }

    /** 同一连接从待确认到进房再到退房，按 Redis 中的实时状态决定是否续房。 */
    @Test
    void heartbeatTracksRoomConfirmation() {
        // 房间索引使用固定前缀，使用独立测试编号避免接触实际用户的房间状态。
        String userId = "it-" + UUID.randomUUID();
        String login = sessions.issue(userId, CLIENT).sessionId();
        String connection = presence.connect(userId, login, "instance-a").connectionId();
        var index = redis.<String, String>getMap(RoomRedisKeys.user(userId));
        try {
            index.fastPut("login", login);
            assertFalse(presence.heartbeat(userId, login, connection).roomJoined());
            index.fastPut("joined", "1");
            assertTrue(presence.heartbeat(userId, login, connection).roomJoined());
            index.fastRemove("joined");
            assertFalse(presence.heartbeat(userId, login, connection).roomJoined());
        } finally {
            index.delete();
        }
    }

    /** 真实 Redis 下，失败批次不得推进进度，成功后可由另一轮接续。 */
    @Test
    void scheduledBatchResumesAfterFailure() {
        String key = presencePrefix + "batch";
        try {
            com.voice.infrastructure.redis.RedisBatch.scan(redis, key, cursor -> 7L);
            assertThrows(IllegalStateException.class, () ->
                    com.voice.infrastructure.redis.RedisBatch.scan(redis, key, cursor -> {
                        throw new IllegalStateException("batch");
                    }));
            com.voice.infrastructure.redis.RedisBatch.scan(redis, key, cursor -> {
                assertEquals(7L, cursor);
                return null;
            });
            assertEquals(0L, redis.getAtomicLong(key + ":cursor").get());
        } finally {
            redis.getKeys().delete(key + ":cursor");
        }
    }

    @Test
    void timeoutGoesOfflineWithoutHeartbeat() throws Exception {
        properties.getPresence().setConnectionTtl(Duration.ofSeconds(2));
        LoginSessions.Issued issued = login();
        presence.connect(ACCOUNT_ID, issued.sessionId(), "instance-a");
        Thread.sleep(2500);
        assertEquals(0L, presence.countOnlineUsers());
        assertFalse(presence.isOnline(ACCOUNT_ID));
        // 清理前序号仍在，但账号不允许出现在 App 候选中。清理后连序号也要移除。
        var store = new PresenceStore(redis, properties, sessions);
        assertEquals("", store.recentOnline(null, 10).getFirst().userId());
        List<String> offline = presence.cleanupExpired();
        assertTrue(store.recentOnline(null, 10).isEmpty());
        assertEquals(List.of(ACCOUNT_ID), offline);
        UserAccountMapper accounts = (UserAccountMapper) ReflectionTestUtils.getField(presence, "accounts");
        org.mockito.Mockito.verify(accounts).updateOfflineBatch(org.mockito.ArgumentMatchers.eq(offline), any());
        assertFalse(presence.isOnline(ACCOUNT_ID));
    }

    /** 清理配置独立于分页上限，满批后按预算留给下一轮继续处理。 */
    @Test
    void cleanupUsesBoundedBatches() {
        var config = properties.getPresence();
        int originalLimit = config.getOnlineScanLimit();
        try {
            config.setOnlineScanLimit(1);
            config.setCleanupBatchSize(2);
            config.setCleanupMaxBatches(2);
            config.setCleanupBudgetMs(5000);
            var users = redis.<String>getScoredSortedSet(presencePrefix + "users");
            var order = redis.<String>getScoredSortedSet(presencePrefix + "order");
            for (int i = 1; i <= 5; i++) {
                String id = Integer.toString(91000100 + i);
                users.add(i, id);
                order.add(i, id);
            }
            assertEquals(List.of("91000101", "91000102", "91000103", "91000104"), presence.cleanupExpired());
            assertEquals(1, users.size());
            assertEquals(1, order.size());
            assertEquals(List.of("91000105"), presence.cleanupExpired());
            assertTrue(presence.cleanupExpired().isEmpty());
            assertTrue(order.isEmpty());
        } finally {
            config.setOnlineScanLimit(originalLimit);
            config.setCleanupBatchSize(500);
            config.setCleanupMaxBatches(20);
            config.setCleanupBudgetMs(100);
        }
    }

    /** 用户索引落后于真实连接时只修正截止时间，不能误判下线。 */
    @Test
    void cleanupRepairsStaleIndexWithoutDroppingActiveConnection() {
        var issued = login();
        var active = presence.connect(ACCOUNT_ID, issued.sessionId(), "instance-a");
        var users = redis.<String>getScoredSortedSet(presencePrefix + "users");
        users.add(1, ACCOUNT_ID);
        assertTrue(presence.cleanupExpired().isEmpty());
        assertEquals(active.expireAt(), users.getScore(ACCOUNT_ID).longValue());
        assertTrue(presence.heartbeat(ACCOUNT_ID, issued.sessionId(), active.connectionId()).accepted());
    }

    /** 多页失效连接夹杂当前登录时，删除不能跳过后续成员。 */
    @Test
    void invalidatesMultiplePagesWithoutSkippingOrRemovingNewLogin() {
        var issued = login();
        var active = presence.connect(ACCOUNT_ID, issued.sessionId(), "instance-a");
        String key = presencePrefix + "user:" + ACCOUNT_ID + ":connections";
        var stale = redis.createBatch();
        for (int i = 0; i < 260; i++) {
            String id = "stale-" + i;
            stale.<String>getScoredSortedSet(key).addAsync(active.expireAt() - 130 + i, id);
            stale.<String, String>getMap(presencePrefix + "conn:" + id).fastPutAsync("sessionId", "old");
        }
        stale.execute();
        presence.invalidateByReplace(ACCOUNT_ID, issued.sessionId());
        assertEquals(List.of(active.connectionId()), List.copyOf(redis.<String>getScoredSortedSet(key).readAll()));
        assertTrue(presence.isOnline(ACCOUNT_ID));
    }

    @Test
    void delayedInvalidationKeepsLatestConnection() {
        LoginSessions.Issued first = login();
        presence.connect(ACCOUNT_ID, first.sessionId(), "a");
        LoginSessions.Issued next = login();
        PresenceConnectResult active = presence.connect(ACCOUNT_ID, next.sessionId(), "b");
        presence.invalidateByReplace(ACCOUNT_ID, next.sessionId());
        presence.invalidateByLogout(ACCOUNT_ID);
        presence.invalidateByReplace(ACCOUNT_ID, first.sessionId());
        assertTrue(presence.isOnline(ACCOUNT_ID));
        assertTrue(presence.heartbeat(ACCOUNT_ID, next.sessionId(), active.connectionId()).expireAt() > 0);
    }

    @Test
    void logoutClearsPresenceAndPublishesKick() throws Exception {
        LoginSessions.Issued issued = login();
        presence.connect(ACCOUNT_ID, issued.sessionId(), "instance-a");
        List<String> messages = new CopyOnWriteArrayList<>();
        CountDownLatch latch = new CountDownLatch(1);
        int listenerId = listen(messages, latch);
        try {
            sessions.revoke(ACCOUNT_ID);
            presence.invalidateByLogout(ACCOUNT_ID);
            assertTrue(latch.await(5, TimeUnit.SECONDS));
            assertFalse(presence.isOnline(ACCOUNT_ID));
            PresenceKickNotice notice = PresenceKickNotice.parse(messages.get(0));
            assertEquals(ACCOUNT_ID, notice.userId());
            assertEquals(issued.sessionId(), notice.sessionId());
            assertEquals("TARGET_LOGOUT", notice.reason());
        } finally {
            redis.getTopic(presence.kickChannel()).removeListener(listenerId);
        }
    }

    @Test
    void reconnectOverlapKeepsUserOnline() {
        LoginSessions.Issued issued = login();
        PresenceConnectResult first = presence.connect(ACCOUNT_ID, issued.sessionId(), "instance-a");
        PresenceConnectResult second = presence.connect(ACCOUNT_ID, issued.sessionId(), "instance-a");
        assertFalse(second.becameOnline());
        assertNotEquals(first.connectionId(), second.connectionId());
        PresenceDisconnectResult oldGone = presence.disconnect(ACCOUNT_ID, issued.sessionId(), first.connectionId());
        assertFalse(oldGone.becameOffline());
        assertTrue(presence.isOnline(ACCOUNT_ID));
        PresenceHeartbeatResult late = presence.heartbeat(ACCOUNT_ID, issued.sessionId(), first.connectionId());
        assertFalse(late.accepted());
        assertTrue(presence.isOnline(ACCOUNT_ID));
        PresenceDisconnectResult last = presence.disconnect(ACCOUNT_ID, issued.sessionId(), second.connectionId());
        assertTrue(last.becameOffline());
        assertFalse(presence.isOnline(ACCOUNT_ID));
    }

    @Test
    void lateHeartbeatAfterReplaceIsRejected() throws Exception {
        LoginSessions.Issued first = login();
        PresenceConnectResult connected = presence.connect(ACCOUNT_ID, first.sessionId(), "instance-a");
        List<String> messages = new CopyOnWriteArrayList<>();
        CountDownLatch latch = new CountDownLatch(1);
        int listenerId = listen(messages, latch);
        try {
            LoginSessions.Issued second = login();
            UserPresenceServiceImpl other = presenceService();
            other.invalidateByReplace(ACCOUNT_ID, second.sessionId());
            assertTrue(latch.await(5, TimeUnit.SECONDS));
            PresenceKickNotice notice = PresenceKickNotice.parse(messages.get(0));
            assertEquals(ACCOUNT_ID, notice.userId());
            assertEquals(first.sessionId(), notice.sessionId());
            assertEquals("TARGET_REPLACED", notice.reason());
            PresenceHeartbeatResult beat = presence.heartbeat(ACCOUNT_ID, first.sessionId(), connected.connectionId());
            assertFalse(beat.accepted());
            assertFalse(presence.isOnline(ACCOUNT_ID));
            PresenceConnectResult next = other.connect(ACCOUNT_ID, second.sessionId(), "instance-b");
            assertTrue(next.becameOnline());
            assertTrue(other.isOnline(ACCOUNT_ID));
        } finally {
            redis.getTopic(presence.kickChannel()).removeListener(listenerId);
        }
    }

    @Test
    void oldSessionCannotReconnectAfterReplace() {
        LoginSessions.Issued first = login();
        presence.connect(ACCOUNT_ID, first.sessionId(), "instance-a");
        LoginSessions.Issued second = login();
        presence.invalidateByReplace(ACCOUNT_ID, second.sessionId());
        assertFalse(presence.isOnline(ACCOUNT_ID));
        BizException ex = assertThrows(BizException.class,
                () -> presence.connect(ACCOUNT_ID, first.sessionId(), "instance-a"));
        assertEquals(ErrorCode.SESSION_REVOKED, ex.errorCode());
        PresenceConnectResult connected = presence.connect(ACCOUNT_ID, second.sessionId(), "instance-b");
        assertTrue(connected.becameOnline());
        assertTrue(presence.isOnline(ACCOUNT_ID));
    }

    @Test
    void expiredMembersAreNotCounted() throws Exception {
        properties.getPresence().setConnectionTtl(Duration.ofSeconds(2));
        LoginSessions.Issued issued = login();
        presence.connect(ACCOUNT_ID, issued.sessionId(), "instance-a");
        LoginSessions.Issued other = sessions.issue(OTHER_ID, CLIENT);
        properties.getPresence().setConnectionTtl(Duration.ofSeconds(90));
        presence.connect(OTHER_ID, other.sessionId(), "instance-a");
        Thread.sleep(2500);
        assertEquals(1L, presence.countOnlineUsers());
        assertEquals(List.of(OTHER_ID), presence.listOnlineUserIds(0, 10));
        assertTrue(presence.listOnlineUserIds(Long.MAX_VALUE, 10).isEmpty());
        Map<String, Boolean> batch = presence.batchIsOnline(List.of(ACCOUNT_ID, OTHER_ID, "1", OTHER_ID));
        assertEquals(List.of(ACCOUNT_ID, OTHER_ID, "1"), List.copyOf(batch.keySet()));
        assertFalse(batch.get(ACCOUNT_ID));
        assertTrue(batch.get(OTHER_ID));
        assertFalse(batch.get("1"));
    }

    @Test
    void redisOutageIsUnavailableNotOffline() {
        RedissonClient template = mock(RedissonClient.class);
        when(template.getRedisNodes(org.redisson.api.redisnode.RedisNodes.SINGLE)).thenThrow(new RedisException("down"));
        when(template.getScript()).thenThrow(new RedisException("down"));
        UserPresenceServiceImpl offline = new UserPresenceServiceImpl();
        ReflectionTestUtils.setField(offline, "redis", template);
        ReflectionTestUtils.setField(offline, "properties", properties);
        ReflectionTestUtils.setField(offline, "loginSessions", sessions);
        ReflectionTestUtils.setField(offline, "accounts", mapper());
        offline.init();
        BizException ex = assertThrows(BizException.class, () -> offline.isOnline(ACCOUNT_ID));
        assertEquals(ErrorCode.PRESENCE_UNAVAILABLE, ex.errorCode());
        assertThrows(BizException.class, () -> offline.countOnlineUsers());
        var store = new PresenceStore(template, properties, sessions);
        assertEquals(ErrorCode.PRESENCE_UNAVAILABLE,
                assertThrows(BizException.class, () -> store.recentOnline(null, 10)).errorCode());
    }

    @Test
    void concurrentConnectHeartbeatDisconnectStayConsistent() throws Exception {
        LoginSessions.Issued issued = login();
        PresenceConnectResult connected = presence.connect(ACCOUNT_ID, issued.sessionId(), "instance-a");
        ExecutorService pool = Executors.newFixedThreadPool(3);
        CyclicBarrier barrier = new CyclicBarrier(3);
        try {
            Future<PresenceConnectResult> connect = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return presence.connect(ACCOUNT_ID, issued.sessionId(), "instance-a");
            });
            Future<PresenceHeartbeatResult> beat = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return presence.heartbeat(ACCOUNT_ID, issued.sessionId(), connected.connectionId());
            });
            Future<PresenceDisconnectResult> gone = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return presence.disconnect(ACCOUNT_ID, issued.sessionId(), connected.connectionId());
            });
            PresenceConnectResult extra = connect.get(10, TimeUnit.SECONDS);
            beat.get(10, TimeUnit.SECONDS);
            gone.get(10, TimeUnit.SECONDS);
            if (presence.isOnline(ACCOUNT_ID)) {
                presence.disconnect(ACCOUNT_ID, issued.sessionId(), extra.connectionId());
            }
            assertFalse(presence.isOnline(ACCOUNT_ID));
            assertEquals(0L, presence.countOnlineUsers());
        } finally {
            pool.shutdownNow();
        }
    }

    /** 监听真实频道，保证订阅完成后再触发踢人。 */
    private int listen(List<String> messages, CountDownLatch latch) {
        return redis.getTopic(presence.kickChannel()).addListener(String.class, (channel, payload) -> {
            messages.add(payload);
            latch.countDown();
        });
    }

    private static UserPresenceServiceImpl presenceService() {
        UserPresenceServiceImpl service = new UserPresenceServiceImpl();
        ReflectionTestUtils.setField(service, "redis", redis);
        ReflectionTestUtils.setField(service, "properties", properties);
        ReflectionTestUtils.setField(service, "loginSessions", sessions);
        ReflectionTestUtils.setField(service, "accounts", mapper());
        service.init();
        return service;
    }

    private static UserAccountMapper mapper() {
        UserAccountMapper mapper = mock(UserAccountMapper.class);
        when(mapper.updateLastOnlineAt(anyString(), any())).thenReturn(1);
        when(mapper.updateLastOfflineAt(anyString(), any())).thenReturn(1);
        return mapper;
    }

    private static LoginSessions.Issued login() {
        return sessions.issue(ACCOUNT_ID, CLIENT);
    }

    private static void cleanup(String prefix) {
        if (redis == null || prefix == null || prefix.isBlank()) {
            return;
        }
        try {
            // 仅在测试中扫描本次随机前缀，不清理共享库的其他键。
            redis.getKeys().getKeysByPattern(prefix + "*").forEach(key -> redis.getKeys().delete(key));
        } catch (RedisException ex) {
            // 远程 Redis 短暂连不上时，清理失败不能算进用例
        }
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
            return new RedisEndpoint(resolve(value(block, "host")), Integer.parseInt(resolve(value(block, "port"))),
                    resolve(value(block, "password")));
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
