package com.voice.user.manager;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.config.VoiceProperties;
import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.user.model.PresenceConnectResult;
import com.voice.user.model.PresenceDisconnectResult;
import com.voice.user.model.PresenceHeartbeatResult;
import org.redisson.api.RedissonClient;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 在线状态的 Redis 读写。时钟用 TIME，Java 不把本机时间当 score。
 *
 * @author scx
 */
public class PresenceStore {
    /** 批量查询在线状态时每批人数。 */
    private static final int BATCH_SIZE = 500;

    /** 在线索引和连接状态的 Redis 操作。 */
    private final PresenceRedis storage;

    /** 复用登录服务的当前会话键。 */
    public PresenceStore(RedissonClient redis, VoiceProperties properties, LoginSessions loginSessions) {
        storage = new PresenceRedis(redis, properties, loginSessions);
    }

    /** 同时校验当前登录和登记连接，只有首次上线才记录时间。 */
    public PresenceConnectResult connect(String userId, String sessionId, String instanceId) {
        String connectionId = UUID.randomUUID().toString().replace("-", "");
        String raw = storage.eval(PresenceScripts.CONNECT, List.of(storage.usersKey(), storage.connectionsKey(userId),
                storage.connKey(connectionId), storage.accountSessionKey(userId), storage.orderKey(), storage.sequenceKey()), userId, sessionId, instanceId,
                Long.toString(storage.ttlMillis()), connectionId);
        if ("REJECT".equals(storage.status(raw))) {
            throw new BizException(ErrorCode.SESSION_REVOKED);
        }
        String[] parts = checked(raw, 3);
        return new PresenceConnectResult(connectionId, storage.number(parts[1]), "BECAME_ONLINE".equals(parts[2]));
    }

    /** 已断开或已换登录的连接禁止通过心跳恢复。 */
    public PresenceHeartbeatResult heartbeat(String userId, String sessionId, String connectionId) {
        String raw = storage.eval(PresenceScripts.HEARTBEAT, List.of(storage.usersKey(), storage.connectionsKey(userId),
                storage.connKey(connectionId), storage.accountSessionKey(userId), storage.orderKey(), storage.sequenceKey(),
                RoomRedisKeys.user(userId)), userId, sessionId, connectionId,
                Long.toString(storage.ttlMillis()));
        if ("REJECT".equals(storage.status(raw))) {
            return PresenceHeartbeatResult.reject();
        }
        String[] parts = checked(raw, 3);
        return new PresenceHeartbeatResult(true, storage.number(parts[1]), "1".equals(parts[2]));
    }

    /** 只移除目标连接，避免影响同账号其他连接。 */
    public PresenceDisconnectResult disconnect(String userId, String connectionId) {
        String raw = storage.eval(PresenceScripts.DISCONNECT, List.of(storage.usersKey(), storage.connectionsKey(userId),
                storage.connKey(connectionId), storage.orderKey()), userId, connectionId);
        return new PresenceDisconnectResult("BECAME_OFFLINE".equals(checked(raw, 2)[1]));
    }

    /** 不完整的返回值不能视作业务成功。 */
    private String[] checked(String raw, int size) {
        String[] parts = raw.split("\\|", -1);
        if (parts.length != size || !"OK".equals(parts[0])) {
            throw storage.unavailable();
        }
        return parts;
    }

    /** 批量查询并保留首次出现的顺序。 */
    public Map<String, Boolean> batchIsOnline(Collection<String> userIds) {
        Map<String, Boolean> result = LinkedHashMap.newLinkedHashMap(16);
        List<String> ids = uniqueIds(userIds, result);
        // 限制每次批量读取的请求大小，空集合无需访问 Redis。
        for (int from = 0; from < ids.size(); from += BATCH_SIZE) {
            applyChunk(ids.subList(from, Math.min(from + BATCH_SIZE, ids.size())), result);
        }
        return result;
    }

    /** 根据 Redis 时间排除尚未被定时任务删除的过期记录。 */
    public long countOnlineUsers() {
        return storage.queryOnline((users, now) -> (long) users.count(now, true, Double.POSITIVE_INFINITY, true));
    }

    /** 单次读取受配置上限约束。 */
    public List<String> listOnlineUserIds(long offset, int limit) {
        int size = Math.min(Math.max(limit, 1), storage.scanLimit());
        // 用户号空间小于整数上限，超出范围的偏移不能截断后回到首页。
        if (offset > Integer.MAX_VALUE) {
            return List.of();
        }
        return storage.queryOnline((users, now) -> List.copyOf(users.valueRange(
                now, true, Double.POSITIVE_INFINITY, true, (int) Math.max(0, offset), size)));
    }

    /**
     * 在线名单的位置。已失效的用户不带账号，只用于推进查询。
     *
     * @author scx
     */
    public record OnlineEntry(
            /** 单调递增的上线序号。 */
            long sequence,
            /** 有效连接所属的 8 位用户号，失效时为空串。 */
            String userId) {
    }

    /** 按上线序号倒序读取一批候选。游标对应的用户已经离线时也能继续向后取。 */
    public List<OnlineEntry> recentOnline(Long before, int limit) {
        return storage.recentOnline(before, limit);
    }

    /** 仅清理过期登录，最后一条有效连接消失才记录离线。
     */
    public boolean invalidate(String userId, String expected, String reason) {
        String raw = storage.eval(PresenceScripts.INVALIDATE,
                List.of(storage.usersKey(), storage.connectionsKey(userId), storage.accountSessionKey(userId), storage.orderKey()),
                userId, storage.connPrefix(), expected, kickChannel(), reason);
        // 原先有连接被清掉，调用方才写最近下线时间。
        if ("BECAME_OFFLINE".equals(raw)) {
            return true;
        }
        // 本来就不在线，清连接成功但不必改下线时间。
        if ("OK".equals(raw)) {
            return false;
        }
        throw storage.unavailable();
    }

    /**
     * 过期清理按候选数量判断是否还有下一批，重连用户不会出现在离线结果中。
     *
     * @author scx
     */
    public record CleanupBatch(
            /** 查询得到的候选人数。 */
            int scanned,
            /** 复核后确实离线的用户号。 */
            List<String> offline) {
        /** 保留当前批次结果，避免调用方改写。 */
        public CleanupBatch {
            offline = List.copyOf(offline);
        }
    }

    /** 每次从最早的到期时间重新读取，前批已删除的成员不会造成偏移。 */
    public CleanupBatch cleanupExpired(int limit) {
        var expired = storage.queryOnline((users, now) ->
                users.valueRange(Double.NEGATIVE_INFINITY, true, now, false, 0, Math.clamp(limit, 1, 1000)));
        if (expired.isEmpty()) {
            return new CleanupBatch(0, List.of());
        }
        return new CleanupBatch(expired.size(), removeExpired(expired));
    }

    /** 在 Redis 内复核，不能直接删除查询后已经续期的用户。 */
    private List<String> removeExpired(Collection<String> expired) {
        List<String> args = new ArrayList<>(expired.size() + 1);
        args.add(storage.keyPrefix());
        args.addAll(expired);
        String raw = storage.eval(PresenceScripts.CLEANUP_EXPIRED, List.of(storage.usersKey(), storage.orderKey()),
                args.toArray(String[]::new));
        // OK 表示这轮没有人因为过期离线。
        if ("OK".equals(raw)) {
            return List.of();
        }
        // 不是 OFFLINE 前缀说明脚本返回坏了，不能把乱码拆成用户号。
        if (!"OFFLINE".equals(storage.status(raw))) {
            throw storage.unavailable();
        }
        String body = raw.length() <= 8 ? "" : raw.substring(8);
        return storage.parseUserIds(body);
    }

    /**
     * 发布业务推送。失败抛出，由 Outbox 留下 PENDING。
     */
    public void publishPush(String payload) {
        storage.publish(pushChannel(), payload);
    }

    /**
     * 跨实例踢人使用的 Redis 频道。
     */
    public String kickChannel() {
        return storage.kickChannel();
    }

    /**
     * 跨实例业务推送使用的 Redis 频道。
     */
    public String pushChannel() {
        return storage.pushChannel();
    }

    /** 按输入顺序去重并初始化查询结果。 */
    private List<String> uniqueIds(Collection<String> userIds, Map<String, Boolean> result) {
        List<String> unique = new ArrayList<>();
        // 调用方没传集合时按没有人查，不抛空指针。
        if (userIds == null) {
            return unique;
        }
        for (String id : userIds) {
            // 空号和重复号不进 Redis。先放 false，后面只有在线的会被改成 true。
            if (id != null && !id.isBlank() && !result.containsKey(id)) {
                result.put(id, Boolean.FALSE);
                unique.add(id);
            }
        }
        return unique;
    }

    /** 按请求顺序读取到期时间，缺少分数表示没有在线连接。 */
    private void applyChunk(List<String> chunk, Map<String, Boolean> result) {
        storage.queryOnline((users, now) -> {
            List<Double> scores = users.getScore(chunk);
            if (scores.size() != chunk.size()) {
                throw storage.unavailable();
            }
            for (int i = 0; i < chunk.size(); i++) {
                Double deadline = scores.get(i);
                result.put(chunk.get(i), deadline != null && deadline >= now);
            }
            return result;
        });
    }
}
