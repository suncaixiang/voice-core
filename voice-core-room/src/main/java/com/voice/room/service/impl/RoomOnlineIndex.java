package com.voice.room.service.impl;

import com.voice.infrastructure.redis.RedisScripts;
import com.voice.infrastructure.redis.RoomRedisKeys;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 按七位房间号遍历在线索引，首页等概率选取起点，每个游标只绕行一圈。
 *
 * @author scx
 */
@Component
class RoomOnlineIndex {
    /** 在线房间共用零分有序集合，按字典序翻页。 */
    private static final String ONLINE = RoomRedisKeys.BASE + "online";

    /** 回收旧实例遗留的空房索引。 */
    private static final String PRUNE_SCRIPT = RedisScripts.load("room/prune.lua");

    /** 在线房间索引。 */
    private final RedissonClient redis;
    /** 有效心跳与头像。 */
    private final RoomSnapshots snapshots;

    /** 注入索引客户端和房间快照读取器。 */
    RoomOnlineIndex(RedissonClient redis, RoomSnapshots snapshots) {
        this.redis = redis;
        this.snapshots = snapshots;
    }

    /** 只对在线列表的空房候选再次原子核验，普通卡片查询不清理索引。 */
    List<RoomOnlinePreview> onlineRooms(String start, String after, int limit) {
        try {
            var rooms = page(redis, start, after, limit);
            var rows = snapshots.activePreviews(rooms);
            String[] empty = rows.stream().filter(row -> row.onlineCount() == 0)
                    .map(RoomOnlinePreview::roomNo).toArray(String[]::new);
            if (empty.length > 0) {
                RoomScripts.execute(redis, "prune", PRUNE_SCRIPT, empty);
            }
            return rows;
        } catch (RedisException ex) {
            throw RoomScripts.unavailable("onlineRooms", ex);
        }
    }

    /** 按游标读取有界候选，即使上页末间已退出也能继续翻页。 */
    static List<String> page(RedissonClient redis, String start, String after, int limit) {
        var online = redis.getLexSortedSet(ONLINE);
        String origin = start;
        if (origin.isEmpty()) {
            int count = online.size();
            if (count == 0) {
                return List.of();
            }
            // 选取排名期间可能有人退房，索引缩短时从当前首间开始。
            int rank = ThreadLocalRandom.current().nextInt(count);
            origin = online.range(rank, rank).stream().findFirst().orElse("");
        }
        if (!after.isEmpty() && after.compareTo(origin) < 0) {
            return List.copyOf(online.range(after, false, origin, false, 0, limit));
        }
        String from = after.isEmpty() ? origin : after;
        List<String> rooms = new ArrayList<>(online.rangeTail(from, after.isEmpty(), 0, limit));
        // 起点已经在首段出现，第二段严格排除它。
        if (rooms.size() < limit && !origin.isEmpty()) {
            rooms.addAll(online.rangeHead(origin, false, 0, limit - rooms.size()));
        }
        return rooms;
    }
}
