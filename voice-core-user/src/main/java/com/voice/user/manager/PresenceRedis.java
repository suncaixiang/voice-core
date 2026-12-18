package com.voice.user.manager;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.config.VoiceProperties;
import com.voice.infrastructure.redis.RedisScripts;
import org.redisson.api.BatchOptions;
import org.redisson.api.RedissonClient;
import org.redisson.client.protocol.ScoredEntry;
import org.redisson.api.RScoredSortedSet;
import org.redisson.api.redisnode.RedisNodes;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 管理在线状态的 Redis 键、索引查询和原子操作。时钟用 Redis TIME。
 *
 * @author scx
 */
final class PresenceRedis {
    /** 日志。 */
    private static final Logger LOG = LoggerFactory.getLogger(PresenceRedis.class);
    /** 缺省键前缀。 */
    private static final String DEFAULT_PREFIX = "{presence}:";

    /** Redis。 */
    private final RedissonClient redis;
    /** 心跳、有效期和键前缀。 */
    private final VoiceProperties properties;
    /** 核对当前登录会话。 */
    private final LoginSessions loginSessions;

    /**
     * 绑定 Redis、配置和登录会话前缀。
     */
    PresenceRedis(RedissonClient redis, VoiceProperties properties, LoginSessions loginSessions) {
        this.redis = redis;
        this.properties = properties;
        this.loginSessions = loginSessions;
    }

    /**
     * 执行返回字符串的脚本。空结果视为 Redis 不可用。
     */
    String eval(String script, List<String> keys, String... args) {
        try {
            String result = RedisScripts.text(redis, script, keys, args);
            if (result == null || result.isBlank()) {
                throw unavailable();
            }
            return result;
        } catch (BizException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            // Redis 故障按在线服务不可用，不能把人误判成离线。
            LOG.error("presence redis failed", ex);
            throw unavailable(ex);
        }
    }

    /** 按上线序号取候选，再同时复核序号和心跳，重连账号不能占用旧游标。 */
    List<PresenceStore.OnlineEntry> recentOnline(Long before, int limit) {
        return queryOnline((users, now) -> {
            double upper = before == null ? Double.POSITIVE_INFINITY : before.doubleValue();
            var order = redis.<String>getScoredSortedSet(orderKey());
            var rows = List.copyOf(order.entryRangeReversed(Double.NEGATIVE_INFINITY, true, upper, false, 0, limit));
            if (rows.isEmpty()) {
                return List.of();
            }
            var ids = rows.stream().map(ScoredEntry::getValue).toList();
            var batch = redis.createBatch(BatchOptions.defaults()
                    .executionMode(BatchOptions.ExecutionMode.IN_MEMORY_ATOMIC));
            var sequences = batch.<String>getScoredSortedSet(orderKey()).getScoreAsync(ids);
            var deadlines = batch.<String>getScoredSortedSet(usersKey()).getScoreAsync(ids);
            batch.execute();
            List<PresenceStore.OnlineEntry> result = new ArrayList<>(rows.size());
            for (int i = 0; i < rows.size(); i++) {
                var row = rows.get(i);
                Double deadline = deadlines.join().get(i);
                boolean active = row.getScore().equals(sequences.join().get(i)) && deadline != null && deadline >= now;
                // 过期或已换序号的位置只推进游标。
                result.add(new PresenceStore.OnlineEntry(row.getScore().longValue(), active ? row.getValue() : ""));
            }
            return result;
        });
    }

    /** 使用与心跳写入一致的 Redis 时钟查询在线索引。 */
    <T> T queryOnline(BiFunction<RScoredSortedSet<String>, Long, T> query) {
        try {
            var time = redis.getRedisNodes(RedisNodes.SINGLE).getInstance().time();
            long now = time.getSeconds() * 1000L + time.getMicroseconds() / 1000;
            return query.apply(redis.getScoredSortedSet(usersKey()), now);
        } catch (BizException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            // 索引或时钟不可用时不能把用户误报为离线。
            LOG.error("presence redis failed", ex);
            throw unavailable(ex);
        }
    }

    /**
     * 发布到 Redis 频道。踢人和业务推送都走这里。
     */
    void publish(String channel, String payload) {
        try {
            redis.getTopic(channel).publish(payload);
        } catch (RuntimeException ex) {
            LOG.error("presence publish failed", ex);
            throw unavailable(ex);
        }
    }

    /**
     * 全局在线集合。
     */
    String usersKey() {
        return prefix() + "users";
    }

    /** 全站名单按首次上线顺序翻页，不随心跳到期时间变化。 */
    String orderKey() {
        return prefix() + "order";
    }

    /** 同毫秒内多次上线也分配不同位置，断线移除后不复用旧游标。 */
    String sequenceKey() {
        return prefix() + "sequence";
    }

    /**
     * 该账号的连接集合。
     */
    String connectionsKey(String userId) {
        return prefix() + "user:" + userId + ":connections";
    }

    /**
     * 单条连接 Hash。
     */
    String connKey(String connectionId) {
        return prefix() + "conn:" + connectionId;
    }

    /**
     * 当前登录会话键。
     */
    String accountSessionKey(String userId) {
        return loginSessions.redisPrefix() + "user:" + userId;
    }

    /**
     * 在线状态键前缀，带 hash tag。
     */
    String keyPrefix() {
        return prefix();
    }

    /**
     * 连接 Hash 的键前缀，invalidate 用来按连接编号拼接。
     */
    String connPrefix() {
        return prefix() + "conn:";
    }

    /**
     * 跨实例踢人频道。
     */
    String kickChannel() {
        return prefix() + kickSuffix();
    }

    /**
     * 跨实例业务推送频道。只传帧，不踢人。
     */
    String pushChannel() {
        return prefix() + "push";
    }

    /**
     * 单条连接有效期毫秒。
     */
    long ttlMillis() {
        Duration ttl = presence().getConnectionTtl();
        // 连接有效期没配或配成 0，心跳无法续期，直接拒绝。
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new BizException(ErrorCode.INTERNAL, "在线连接有效期未配置");
        }
        return ttl.toMillis();
    }

    /**
     * 按有效期查询在线列表的人数上限，过期清理使用独立批量。
     */
    int scanLimit() {
        int limit = presence().getOnlineScanLimit();
        return limit < 1 ? 1 : limit;
    }

    /**
     * 把逗号分隔的 8 位用户号拆开。
     */
    List<String> parseUserIds(String raw) {
        // 空串表示这批没有用户号，不必再拆。
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String[] parts = raw.split(",");
        List<String> ids = new ArrayList<>(parts.length);
        for (String part : parts) {
            addUserId(ids, part);
        }
        return ids;
    }

    /**
     * Lua 返回值的状态段。
     */
    String status(String raw) {
        int cut = raw.indexOf('|');
        return cut < 0 ? raw : raw.substring(0, cut);
    }

    /**
     * 把 Lua 里的数字读成 long。
     */
    long number(String raw) {
        try {
            return Long.parseLong(raw);
        } catch (RuntimeException ex) {
            throw unavailable(ex);
        }
    }

    /**
     * Redis 结果不符合约定。
     */
    BizException unavailable() {
        return new BizException(ErrorCode.PRESENCE_UNAVAILABLE);
    }

    private void addUserId(List<String> ids, String part) {
        // 逗号两侧的空段不是用户号，丢掉以免查到空键。
        if (part == null || part.isBlank()) {
            return;
        }
        ids.add(part.strip());
    }

    private String prefix() {
        String value = presence().getRedisKeyPrefix();
        if (value == null || value.isBlank()) {
            // 没配前缀时用带 hash tag 的默认值，同一账号的键才能落在同一个槽。
            value = DEFAULT_PREFIX;
        }
        // 键拼接依赖末尾冒号，配置里漏写时补上。
        return value.endsWith(":") ? value : value + ":";
    }

    private String kickSuffix() {
        String configured = presence().getKickChannel();
        if (configured == null || configured.isBlank()) {
            // 没配频道时用 kick，和 keyPrefix 拼在一起才是完整频道名。
            return "kick";
        }
        String value = configured.strip();
        // 配置如果写成了完整频道，去掉已经由前缀提供的那一段，避免 presence:presence:kick。
        if (value.startsWith("presence:")) {
            return value.substring("presence:".length());
        }
        return value;
    }

    private VoiceProperties.Presence presence() {
        return properties.getPresence();
    }

    private static BizException unavailable(Throwable cause) {
        return new BizException(ErrorCode.PRESENCE_UNAVAILABLE, ErrorCode.PRESENCE_UNAVAILABLE.message(), cause);
    }
}
