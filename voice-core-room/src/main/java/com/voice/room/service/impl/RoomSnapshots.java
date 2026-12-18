package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.redis.RoomRedisKeys;
import org.redisson.api.BatchOptions;
import org.redisson.api.RBatch;
import org.redisson.api.RedissonClient;
import org.redisson.api.redisnode.RedisNodes;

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
final class RoomSnapshots {
    /** 每间房最多三组轮播头像。 */
    private static final int LAST_AVATAR = 8;
    /** 共用字符串编码的客户端。 */
    private final RedissonClient redis;

    /** 使用与房间会话相同的连接。 */
    RoomSnapshots(RedissonClient redis) {
        this.redis = redis;
    }

    /** 同一批次校验已确认成员、当前所在房间和有效心跳。 */
    boolean online(String room, String userId) {
        var batch = atomicBatch();
        var closed = batch.getMap(RoomRedisKeys.info(room)).containsKeyAsync("closed");
        var current = batch.<String, String>getMap(RoomRedisKeys.user(userId)).getAsync("room");
        var member = batch.getMap(RoomRedisKeys.members(room)).containsKeyAsync(userId);
        var deadline = batch.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT).getScoreAsync(userId);
        batch.execute();
        if (closed.join()) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return room.equals(current.join()) && member.join() && deadline.join() != null && deadline.join() > now();
    }

    /** 先获取每房有限个头像候选，第二批原子复核成员和顺序。 */
    List<RoomOnlinePreview> previews(List<String> rooms, boolean onlineOnly) {
        var first = redis.createBatch();
        var windows = rooms.stream().map(room -> first.<String>getScoredSortedSet(RoomRedisKeys.BASE + room + ":order")
                .valueRangeAsync(0, LAST_AVATAR)).toList();
        first.execute();
        long clock = now();
        var batch = atomicBatch();
        List<Supplier<RoomOnlinePreview>> results = new ArrayList<>(rooms.size());
        for (int i = 0; i < rooms.size(); i++) {
            results.add(prepare(batch, rooms.get(i), List.copyOf(windows.get(i).join()), onlineOnly, clock));
        }
        batch.execute();
        return results.stream().map(Supplier::get).toList();
    }

    /** 在线房间按本房截止时间计数，普通列表沿用已确认成员数。 */
    private Supplier<RoomOnlinePreview> prepare(RBatch batch, String room, List<String> ids, boolean onlineOnly, long clock) {
        String prefix = RoomRedisKeys.BASE + room + ":";
        var members = batch.<String, String>getMap(RoomRedisKeys.members(room));
        var size = members.sizeAsync();
        var beats = batch.<String>getScoredSortedSet(onlineOnly ? prefix + "deadlines" : RoomRedisKeys.HEARTBEAT);
        var active = onlineOnly ? beats.countAsync(clock, false, Double.POSITIVE_INFINITY, true) : size;
        if (ids.isEmpty()) {
            return () -> new RoomOnlinePreview(room, Math.min(size.join(), active.join()), List.of());
        }
        var window = batch.<String>getScoredSortedSet(prefix + "order").valueRangeAsync(0, LAST_AVATAR);
        var confirmed = members.getAllAsync(Set.copyOf(ids));
        var scores = beats.getScoreAsync(ids);
        return () -> {
            int total = Math.min(size.join(), active.join());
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
