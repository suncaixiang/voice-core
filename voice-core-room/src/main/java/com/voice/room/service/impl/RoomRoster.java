package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomMemberListView;
import com.voice.room.model.RoomMemberView;
import org.redisson.api.BatchOptions;
import org.redisson.api.RFuture;
import org.redisson.api.RedissonClient;
import org.redisson.client.protocol.ScoredEntry;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 批量读取单房间的有界名单窗口，将房主和在线管理员前置。
 *
 * @author scx
 */
final class RoomRoster {
    /** 共用的字符串编码客户端。 */
    private final RedissonClient redis;
    /** 当前查询限定的房间号。 */
    private final String roomNo;

    /** 一次查询仅访问同一房间的快照。 */
    RoomRoster(RedissonClient redis, String roomNo) {
        this.redis = redis;
        this.roomNo = roomNo;
    }

    /** 先获取少量特殊身份，再按这些用户号批量查询排名和进房时间。 */
    RoomMemberListView read(long offset, int limit, boolean adminsOnly) {
        var batch = redis.createBatch();
        var ownerId = batch.<String>getBucket(RoomRedisKeys.owner(roomNo)).getAsync();
        var closed = batch.getBucket(RoomRedisKeys.closed(roomNo)).isExistsAsync();
        var admins = batch.<String>getSet(RoomRedisKeys.admins(roomNo)).readAllAsync();
        batch.execute();
        String owner = ownerId.join();
        checkReady(closed.join(), owner, admins.join());
        return snapshot(owner, admins.join(), offset, limit, adminsOnly);
    }

    /** 解散优先于缓存回填，缺少权限快照时沿用房间行锁回填机制。 */
    private static void checkReady(boolean closed, String owner, Set<String> admins) {
        if (closed) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        if (owner == null || !admins.contains("ready")) {
            throw new BizException(ErrorCode.BUSY);
        }
    }

    /** 同槽原子批次内复核权限集合，保证成员、排名和版本来自同一时刻。 */
    private RoomMemberListView snapshot(String owner, Set<String> admins, long offset, int limit, boolean adminsOnly) {
        var batch = redis.createBatch(BatchOptions.defaults().executionMode(BatchOptions.ExecutionMode.IN_MEMORY_ATOMIC));
        var ownerId = batch.<String>getBucket(RoomRedisKeys.owner(roomNo)).getAsync();
        var closed = batch.getBucket(RoomRedisKeys.closed(roomNo)).isExistsAsync();
        var current = batch.<String>getSet(RoomRedisKeys.admins(roomNo)).readAllAsync();
        String prefix = RoomRedisKeys.BASE + roomNo + ":";
        var version = batch.getAtomicLong(prefix + "version").getAsync();
        var order = batch.<String>getScoredSortedSet(prefix + "order");
        Map<String, RFuture<Double>> times = LinkedHashMap.newLinkedHashMap(admins.size());
        Map<String, RFuture<Integer>> ranks = LinkedHashMap.newLinkedHashMap(admins.size());
        admins.stream().filter(id -> !"ready".equals(id))
                .forEach(id -> times.put(id, order.getScoreAsync(id)));
        if (!adminsOnly) {
            times.put(owner, order.getScoreAsync(owner));
            times.keySet().forEach(id -> ranks.put(id, order.rankAsync(id)));
        }
        // 最多前置一个房主和全部管理员，只多取相应数量，深分页不扫描前面所有成员。
        int start = (int) Math.max(0, offset - times.size());
        int end = (int) Math.min(Integer.MAX_VALUE, offset + limit - 1);
        var window = adminsOnly ? null : order.entryRangeAsync(start, end);
        var count = adminsOnly ? null : batch.getMap(RoomRedisKeys.members(roomNo)).sizeAsync();
        batch.execute();
        checkReady(closed.join(), ownerId.join(), current.join());
        checkRoles(owner, admins, ownerId.join(), current.join());
        List<RoomMemberView> rows = specialMembers(owner, times, adminsOnly);
        if (adminsOnly) {
            return new RoomMemberListView(rows.size(), version.join(), rows);
        }
        return new RoomMemberListView(count.join(), version.join(),
                page(rows, ranks, window.join(), start, offset, limit));
    }

    /** 角色变化时由快照入口重试整次查询，避免使用过期的优先名单。 */
    private static void checkRoles(String owner, Set<String> admins, String currentOwner, Set<String> current) {
        if (!admins.equals(current) || !owner.equals(currentOwner)) {
            throw new BizException(ErrorCode.ROOM_LIST_CHANGED);
        }
    }

    /** 管理员列表保留离线账号；成员列表按房主、管理员进房排名排列。 */
    private static List<RoomMemberView> specialMembers(String owner, Map<String, RFuture<Double>> times,
                                                        boolean adminsOnly) {
        List<RoomMemberView> rows = new ArrayList<>();
        times.forEach((id, future) -> {
            Double score = future.join();
            if (adminsOnly || score != null) {
                RoomRole role = id.equals(owner) ? RoomRole.OWNER : RoomRole.ADMIN;
                rows.add(new RoomMemberView(id, null, null, role, score != null, score == null ? null : score.longValue()));
            }
        });
        if (!adminsOnly) {
            // 同毫秒加入按用户号排序，与 Redis 有序集合的同分规则一致。
            rows.sort(Comparator.comparing((RoomMemberView row) -> row.roomRole() != RoomRole.OWNER)
                    .thenComparing(RoomMemberView::joinTime).thenComparing(RoomMemberView::userId));
        }
        return rows;
    }

    /** 扣除窗口之前已出现的特殊成员，避免跨页重复或跳过普通用户。 */
    private static List<RoomMemberView> page(List<RoomMemberView> special, Map<String, RFuture<Integer>> ranks,
                                              Collection<ScoredEntry<String>> window, int start, long offset, int limit) {
        List<RoomMemberView> result = new ArrayList<>(limit);
        special.stream().skip(offset).limit(limit).forEach(result::add);
        long moved = ranks.values().stream().map(RFuture::join).filter(rank -> rank != null && rank < start).count();
        long skip = Math.max(0, offset - special.size() - (start - moved));
        window.stream().filter(entry -> !ranks.containsKey(entry.getValue())).skip(skip).limit(limit - result.size())
                .map(entry -> new RoomMemberView(entry.getValue(), null, null, RoomRole.MEMBER, true,
                        entry.getScore().longValue()))
                .forEach(result::add);
        return result;
    }
}
