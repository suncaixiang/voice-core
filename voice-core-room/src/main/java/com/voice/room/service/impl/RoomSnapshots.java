package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.redis.RoomRedisKeys;
import org.redisson.api.BatchOptions;
import org.redisson.api.RBatch;
import org.redisson.api.RedissonClient;
import org.redisson.api.redisnode.RedisNodes;
import org.redisson.client.RedisException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 按房间号批量读取在房状态和列表头像，所有心跳使用 Redis 时间。
 *
 * @author scx
 */
@Component
class RoomSnapshots {
    /** 每间房最多三组轮播头像。 */
    private static final int LAST_AVATAR = 8;
    /** 共用字符串编码的客户端。 */
    private final RedissonClient redis;

    /** 使用与房间会话相同的连接。 */
    RoomSnapshots(RedissonClient redis) {
        this.redis = redis;
    }

    /** 房主拉黑同时撤销待确认凭证，不能只查已确认成员。 */
    String sessionInRoom(String room, String user) {
        var state = redis.<String, String>getMap(RoomRedisKeys.user(user)).getAll(Set.of("room", "sid"));
        return room.equals(state.get("room")) ? state.get("sid") : null;
    }

    /** 按用户号查找已确认且仍有效的房间，不读取对方的登录凭证，也不续期。 */
    String currentRoomNo(String userId) {
        try {
            var index = redis.<String, String>getMap(RoomRedisKeys.user(userId));
            String room = index.get("room");
            if (room == null || confirmedIn(room, userId)) {
                return room;
            }
            // 读索引与复核间可能发生切房，仅在房间号变化时复核一次新房间。
            String next = index.get("room");
            return next != null && !room.equals(next) && confirmedIn(next, userId) ? next : null;
        } catch (RedisException ex) {
            throw RoomScripts.unavailable("track", ex);
        }
    }

    /** 房间关闭后用户索引可能尚未回收，Track 应忽略已关闭的房间。 */
    private boolean confirmedIn(String room, String userId) {
        try {
            return online(room, userId);
        } catch (BizException ex) {
            if (ex.errorCode() == ErrorCode.NOT_FOUND) {
                return false;
            }
            // 存储故障不能当作用户离房，否则会把访问者引向错误的房间。
            throw ex;
        }
    }

    /**
     * 同一时刻核对成员存在且尚未超时。
     */
    boolean online(String roomNo, String targetUserId) {
        return onlineSession(roomNo, targetUserId) != null;
    }

    /** 踢出和拉黑只清理此刻确认在本房的会话，防止误伤新会话。 */
    String onlineSession(String roomNo, String targetUserId) {
        try {
            return readSession(roomNo, targetUserId);
        } catch (RedisException ex) {
            throw RoomScripts.unavailable("online", ex);
        }
    }

    /** 同一批次校验已确认成员、当前所在房间和有效心跳。 */
    private String readSession(String room, String userId) {
        var batch = atomicBatch();
        var closed = batch.getBucket(RoomRedisKeys.closed(room)).isExistsAsync();
        var current = batch.<String, String>getMap(RoomRedisKeys.user(userId)).getAllAsync(java.util.Set.of("room", "joined", "sid"));
        var member = batch.getMap(RoomRedisKeys.members(room)).containsKeyAsync(userId);
        var deadline = batch.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT).getScoreAsync(userId);
        batch.execute();
        if (closed.join()) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        var state = current.join();
        if (!room.equals(state.get("room")) || !state.containsKey("joined") || !member.join()
                || deadline.join() == null || deadline.join() <= now()) {
            return null;
        }
        return state.get("sid");
    }

    /** 普通房间卡片按确认人数展示，只用全局心跳筛选头像。 */
    List<RoomOnlinePreview> previews(List<String> rooms) {
        try {
            return previews(rooms, this::confirmed);
        } catch (RedisException ex) {
            throw RoomScripts.unavailable("previews", ex);
        }
    }

    /** 在线列表按本房有效心跳数展示，空房由索引负责复核。 */
    List<RoomOnlinePreview> activePreviews(List<String> rooms) {
        return previews(rooms, this::active);
    }

    /**
     * 一间房在第二批原子读取中需要的命令，执行后再取结果。
     *
     * @author scx
     */
    @FunctionalInterface
    private interface PreviewQuery {
        /** 将计数和头像复核加入同一个批次。 */
        Supplier<RoomOnlinePreview> prepare(RBatch batch, String room, List<String> ids, long clock);
    }

    /** 普通列表只取已确认人数。 */
    private Supplier<RoomOnlinePreview> confirmed(RBatch batch, String room, List<String> ids, long clock) {
        var size = batch.getMap(RoomRedisKeys.members(room)).sizeAsync();
        return prepare(batch, room, ids, RoomRedisKeys.HEARTBEAT, size::join, clock);
    }

    /** 在线列表的有效人数不得超过已确认人数。 */
    private Supplier<RoomOnlinePreview> active(RBatch batch, String room, List<String> ids, long clock) {
        String key = RoomRedisKeys.BASE + room + ":deadlines";
        var size = batch.getMap(RoomRedisKeys.members(room)).sizeAsync();
        var count = batch.getScoredSortedSet(key).countAsync(clock, false, Double.POSITIVE_INFINITY, true);
        return prepare(batch, room, ids, key, () -> Math.min(size.join(), count.join()), clock);
    }

    /** 先获取每房有限个头像候选，第二批原子复核成员和顺序。 */
    private List<RoomOnlinePreview> previews(List<String> rooms, PreviewQuery query) {
        if (rooms.isEmpty()) {
            return List.of();
        }
        var first = redis.createBatch();
        var windows = rooms.stream().map(room -> first.<String>getScoredSortedSet(RoomRedisKeys.BASE + room + ":order")
                .valueRangeAsync(0, LAST_AVATAR)).toList();
        first.execute();
        long clock = now();
        var batch = atomicBatch();
        List<Supplier<RoomOnlinePreview>> results = new ArrayList<>(rooms.size());
        for (int i = 0; i < rooms.size(); i++) {
            results.add(query.prepare(batch, rooms.get(i), List.copyOf(windows.get(i).join()), clock));
        }
        batch.execute();
        return results.stream().map(Supplier::get).toList();
    }

    /** 同一原子批次中复核头像候选，人数由对应列表的计数规则提供。 */
    private Supplier<RoomOnlinePreview> prepare(RBatch batch, String room, List<String> ids,
                                                String deadlineKey, Supplier<Integer> count, long clock) {
        String prefix = RoomRedisKeys.BASE + room + ":";
        var members = batch.<String, String>getMap(RoomRedisKeys.members(room));
        var beats = batch.<String>getScoredSortedSet(deadlineKey);
        if (ids.isEmpty()) {
            return () -> new RoomOnlinePreview(room, count.get(), List.of());
        }
        var window = batch.<String>getScoredSortedSet(prefix + "order").valueRangeAsync(0, LAST_AVATAR);
        var confirmed = members.getAllAsync(Set.copyOf(ids));
        var scores = beats.getScoreAsync(ids);
        return () -> {
            int total = count.get();
            var avatars = total == 0 ? List.<String>of()
                    : avatars(ids, window.join(), scores.join(), confirmed.join(), clock);
            return new RoomOnlinePreview(room, total, avatars);
        };
    }

    /** 两批之间可能发生切房，仅展示仍在本次窗口内且心跳有效的成员。 */
    private static List<String> avatars(List<String> ids, Iterable<String> window, List<Double> scores,
                                        Map<String, String> confirmed, long clock) {
        List<String> result = new ArrayList<>();
        for (String id : window) {
            int index = ids.indexOf(id);
            Double score = index < 0 ? null : scores.get(index);
            if (score != null && score > clock && confirmed.containsKey(id)) {
                result.add(id);
            }
        }
        return result;
    }

    /** 多个索引需要来自同一时刻。 */
    private RBatch atomicBatch() {
        return redis.createBatch(BatchOptions.defaults().executionMode(BatchOptions.ExecutionMode.IN_MEMORY_ATOMIC));
    }

    /** 与写入心跳的 Redis 服务端对时。 */
    long now() {
        var time = redis.getRedisNodes(RedisNodes.SINGLE).getInstance().time();
        return time.getSeconds() * 1000L + time.getMicroseconds() / 1000;
    }
}
