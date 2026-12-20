package com.voice.room.service.impl;

import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.room.enums.RoomMemberOp;
import com.voice.user.service.UserPresenceService;
import jakarta.annotation.Resource;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 关闭房间准入、分批释放成员以及处理过期心跳。
 *
 * @author scx
 */
@Component
class RoomCleanupStore {
    /** 在线状态连接。 */
    @Resource
    private RedissonClient redis;

    /** 单次过期处理上限。 */
    @Value("${voice.room.cleanup-batch:200}")
    private int batch = 200;

    /** 复用现有跨实例推送频道。 */
    @Resource
    private UserPresenceService presence;

    /** 与长连接服务共享同一环境的房间事件频道。 */
    private String channel() {
        return RoomRedisKeys.channel(presence.pushChannel());
    }

    /** 先移走正式名单并通知房间，传零跳过本次成员遍历。 */
    void beginClose(String roomNo) {
        RoomScripts.run(redis, RoomMemberOp.CLOSE, channel(), roomNo, "0");
    }

    /**
     * 重试也能独立完成关闭准入和分批回收。
     */
    void close(String roomNo) {
        String state;
        do {
            // 每批释放 Redis 执行权，避免大房间一次遍历阻塞其他用户。
            state = RoomScripts.run(redis, RoomMemberOp.CLOSE, channel(), roomNo, Integer.toString(Math.clamp(batch, 1, 1000)));
        } while ("more".equals(state));
    }

    /**
     * 单次限量处理过期心跳，避免阻塞其他房间。
     */
    void cleanup() {
        // 用时间和批次数双重限制追赶速度，给其他 Redis 请求留出执行机会。
        long start = System.nanoTime();
        for (int i = 0; i < 10 && System.nanoTime() - start < 100_000_000L; i++) {
            if (!expireBatch()) {
                return;
            }
        }
        LoggerFactory.getLogger(RoomCleanupStore.class).warn("房间心跳清理达到预算，下一轮继续");
    }

    /** 有界选取心跳到期候选，脚本只负责复核并原子退房。 */
    private boolean expireBatch() {
        int limit = Math.clamp(batch, 1, 1000);
        try {
            var due = redis.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT)
                    .valueRange(Double.NEGATIVE_INFINITY, true, new RoomSnapshots(redis).now(), true, 0, limit);
            if (!due.isEmpty()) {
                List<String> args = new ArrayList<>(due.size() + 1);
                args.add(channel());
                args.addAll(due);
                RoomScripts.run(redis, RoomMemberOp.EXPIRE, args.toArray(String[]::new));
            }
            return due.size() == limit;
        } catch (RedisException ex) {
            throw RoomScripts.unavailable("expire", ex);
        }
    }
}
