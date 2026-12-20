package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomMemberListView;
import com.voice.room.model.RoomMemberView;
import org.redisson.api.BatchOptions;
import org.redisson.api.RBatch;
import org.redisson.api.RFuture;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.redisson.client.protocol.ScoredEntry;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 批量读取单房间的有界名单窗口，将房主和在线管理员前置。
 *
 * @author scx
 */
@Component
class RoomRoster {
    /** 共用的字符串编码客户端。 */
    private final RedissonClient redis;

    /** 注入共享客户端，房间号只在本次查询中使用。 */
    RoomRoster(RedissonClient redis) {
        this.redis = redis;
    }

    /** 成员页只保留在线身份，房主在先，管理员按进房时间排序。 */
    RoomMemberListView members(String roomNo, long offset, int limit) {
        try {
            var roles = roles(roomNo);
            Set<String> priority = new java.util.LinkedHashSet<>(roles.admins());
            priority.remove("ready");
            priority.add(roles.owner());
            var batch = atomicBatch();
            var version = version(batch, roomNo, roles);
            var order = batch.<String>getScoredSortedSet(RoomRedisKeys.BASE + roomNo + ":order");
            List<String> ids = List.copyOf(priority);
            var scores = order.getScoreAsync(ids);
            // 特殊身份在窗口前已经出现的条数决定本页要跳过的普通成员数。
            int start = (int) Math.max(0, offset - ids.size());
            Map<String, RFuture<Integer>> ranks = LinkedHashMap.newLinkedHashMap(ids.size());
            if (start > 0) {
                ids.forEach(id -> ranks.put(id, order.rankAsync(id)));
            }
            int end = (int) Math.min(Integer.MAX_VALUE, offset + limit - 1);
            var window = order.entryRangeAsync(start, end);
            var count = batch.getMap(RoomRedisKeys.members(roomNo)).sizeAsync();
            batch.execute();
            var current = version.get();
            var rows = specialMembers(roles.owner(), ids, scores.join());
            rows.removeIf(row -> !row.online());
            rows.sort(Comparator.comparing((RoomMemberView row) -> row.roomRole() != RoomRole.OWNER)
                    .thenComparing(RoomMemberView::joinTime).thenComparing(RoomMemberView::userId));
            return new RoomMemberListView(count.join(), current.version(), current.memberVersion(),
                    page(rows, priority, ranks, window.join(), start, offset, limit));
        } catch (RedisException ex) {
            throw RoomScripts.unavailable("roster", ex);
        }
    }

    /** 管理员列表保留离线账号，无需读取成员分页窗口。 */
    RoomMemberListView admins(String roomNo) {
        try {
            var roles = roles(roomNo);
            var ids = roles.admins().stream().filter(id -> !"ready".equals(id)).toList();
            var batch = atomicBatch();
            var version = version(batch, roomNo, roles);
            var order = batch.<String>getScoredSortedSet(RoomRedisKeys.BASE + roomNo + ":order");
            var scores = ids.isEmpty() ? null : order.getScoreAsync(ids);
            batch.execute();
            var current = version.get();
            var rows = specialMembers(roles.owner(), ids, scores == null ? List.of() : scores.join());
            return new RoomMemberListView(rows.size(), current.version(), current.memberVersion(), rows);
        } catch (RedisException ex) {
            throw RoomScripts.unavailable("roster", ex);
        }
    }

    /**
     * 第一批读到的角色，保留就绪标记供原子批次复核。
     *
     * @author scx
     */
    private record Roles(String owner, Set<String> admins) {
    }

    /**
     * 同一原子批次中的广播版本和成员游标版本。
     *
     * @author scx
     */
    private record Versions(long version, long memberVersion) {
    }

    /** 同一批读取角色、版本和名单数据，防止分页使用过期角色。 */
    private RBatch atomicBatch() {
        return redis.createBatch(BatchOptions.defaults().executionMode(BatchOptions.ExecutionMode.IN_MEMORY_ATOMIC));
    }

    /** 先获取少量特殊身份，再按这些用户号批量查询排名和进房时间。 */
    private Roles roles(String roomNo) {
        var batch = redis.createBatch();
        var ownerId = batch.<String>getBucket(RoomRedisKeys.owner(roomNo)).getAsync();
        var closed = batch.getBucket(RoomRedisKeys.closed(roomNo)).isExistsAsync();
        var admins = batch.<String>getSet(RoomRedisKeys.admins(roomNo)).readAllAsync();
        batch.execute();
        String owner = ownerId.join();
        checkReady(closed.join(), owner, admins.join());
        return new Roles(owner, admins.join());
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

    /** 在名单批次执行后核对角色，变更时交给快照层按原策略重读。 */
    private static Supplier<Versions> version(RBatch batch, String roomNo, Roles roles) {
        var ownerId = batch.<String>getBucket(RoomRedisKeys.owner(roomNo)).getAsync();
        var closed = batch.getBucket(RoomRedisKeys.closed(roomNo)).isExistsAsync();
        var current = batch.<String>getSet(RoomRedisKeys.admins(roomNo)).readAllAsync();
        String prefix = RoomRedisKeys.BASE + roomNo + ":";
        var version = batch.getAtomicLong(prefix + "version").getAsync();
        var memberVersion = batch.getAtomicLong(prefix + "memberVersion").getAsync();
        return () -> {
            checkReady(closed.join(), ownerId.join(), current.join());
            checkRoles(roles.owner(), roles.admins(), ownerId.join(), current.join());
            return new Versions(version.join(), memberVersion.join());
        };
    }

    /** 角色变化时由快照入口重试整次查询，避免使用过期的优先名单。 */
    private static void checkRoles(String owner, Set<String> admins, String currentOwner, Set<String> current) {
        if (!admins.equals(current) || !owner.equals(currentOwner)) {
            throw new BizException(ErrorCode.ROOM_LIST_CHANGED);
        }
    }

    /** 缺少评分表示离线，是否展示由名单入口决定。 */
    private static List<RoomMemberView> specialMembers(String owner, List<String> ids, List<Double> scores) {
        List<RoomMemberView> rows = new ArrayList<>();
        for (int index = 0; index < ids.size(); index++) {
            String id = ids.get(index);
            Double score = scores.get(index);
            RoomRole role = id.equals(owner) ? RoomRole.OWNER : RoomRole.ADMIN;
            rows.add(new RoomMemberView(id, null, null, role, score != null, score == null ? null : score.longValue()));
        }
        return rows;
    }

    /** 扣除窗口之前已出现的特殊成员，避免跨页重复或跳过普通用户。 */
    private static List<RoomMemberView> page(List<RoomMemberView> special, Set<String> priority, Map<String, RFuture<Integer>> ranks,
                                              Collection<ScoredEntry<String>> window, int start, long offset, int limit) {
        List<RoomMemberView> result = new ArrayList<>(limit);
        special.stream().skip(offset).limit(limit).forEach(result::add);
        long moved = ranks.values().stream().map(RFuture::join).filter(rank -> rank != null && rank < start).count();
        long skip = Math.max(0, offset - special.size() - (start - moved));
        window.stream().filter(entry -> !priority.contains(entry.getValue())).skip(skip).limit(limit - result.size())
                .map(entry -> new RoomMemberView(entry.getValue(), null, null, RoomRole.MEMBER, true,
                        entry.getScore().longValue()))
                .forEach(result::add);
        return result;
    }
}
