package com.voice.room.service.impl;

import com.voice.infrastructure.redis.RoomRedisKeys;
import org.redisson.api.RedissonClient;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 按七位房间号遍历在线索引，首页等概率选取起点，每个游标只绕行一圈。
 *
 * @author scx
 */
final class RoomOnlineIndex {
    /** 在线房间共用零分有序集合，按字典序翻页。 */
    private static final String ONLINE = RoomRedisKeys.BASE + "online";

    private RoomOnlineIndex() {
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
