package com.voice.room.service.impl;

import com.voice.infrastructure.redis.RoomRedisKeys;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.redisson.api.BatchOptions;
import java.util.List;
import org.redisson.api.RSet;
import com.voice.room.enums.RoomStatus;
import com.voice.room.dao.RoomInfoMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import com.voice.room.dao.RoomBlacklistMapper;
import org.redisson.api.RedissonClient;
import java.time.Duration;
import org.springframework.transaction.support.TransactionTemplate;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

/**
 * 按房间缓存黑名单，未拉黑用户不单独占用缓存。
 *
 * @author scx
 */
@Service
class RoomBlacklistStore {
    /** 黑名单关系。 */
    @Resource
    private RoomBlacklistMapper blocks;
    /** 准入缓存。 */
    @Resource
    private RedissonClient redis;
    /** 房间锁。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 回填事务。 */
    @Resource
    private TransactionTemplate transactions;

    /** 已就绪的空集合也包含标记，与不存在的缓存区分。 */
    private static final String READY = "ready";

    /** 只共享回填完成信号，禁止把一个用户的准入结果返回给其他用户。 */
    private final java.util.Map<String, CompletableFuture<Void>> loading = new ConcurrentHashMap<>();

    /** 与准入和心跳脚本共用同一个按房间隔离的集合。 */
    static String key(String room) {
        return RoomRedisKeys.BASE + room + ":blacklist";
    }

    /** 黑名单优先于密码检查，避免改变失败计数。 */
    void requireAllowed(String room, String user) {
        if (blocked(room, user)) {
            throw new BizException(ErrorCode.ROOM_BLACKLISTED);
        }
    }

    /** 一次批量检查就绪标志和用户。首次回填才锁房，排队者不重复读名单。 */
    boolean blocked(String room, String user) {
        RSet<String> members = redis.getSet(key(room));
        var hits = members.containsEach(List.of(READY, user));
        if (hits.contains(READY)) {
            return hits.contains(user);
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            // 已在事务内不能等待需要同一行锁的回填者，也不能发布未提交的名单。
            return blocks.contains(room, user);
        }
        ensureLoaded(room, members);
        var current = members.containsEach(List.of(READY, user));
        if (!current.contains(READY)) {
            throw new BizException(ErrorCode.BUSY);
        }
        return current.contains(user);
    }

    /** 在申请数据库连接之前合并本机并发回填，等待超时不能放行。 */
    private void ensureLoaded(String room, RSet<String> members) {
        var signal = new CompletableFuture<Void>();
        var running = loading.putIfAbsent(room, signal);
        if (running != null) {
            try {
                running.copy().orTimeout(3, TimeUnit.SECONDS).join();
            } catch (java.util.concurrent.CompletionException ex) {
                throw new BizException(ErrorCode.BUSY, ErrorCode.BUSY.message(), ex);
            }
            return;
        }
        try {
            if (!members.contains(READY)) {
                transactions.executeWithoutResult(tx -> reload(room, members));
            }
            signal.complete(null);
        } catch (RuntimeException ex) {
            signal.completeExceptionally(ex);
            throw ex;
        } finally {
            loading.remove(room, signal);
        }
    }

    /** 房间行锁防止其他实例和本次回填同时变更黑名单。 */
    private void reload(String room, RSet<String> members) {
        var row = rooms.lock(room);
        if (row == null || !RoomStatus.ACTIVE.matches(row.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        if (members.contains(READY)) {
            return;
        }
        var ids = new java.util.ArrayList<>(blocks.users(room));
        ids.add(READY);
        var batch = redis.createBatch(BatchOptions.defaults().executionMode(BatchOptions.ExecutionMode.IN_MEMORY_ATOMIC));
        var set = batch.<String>getSet(key(room));
        set.deleteAsync();
        set.addAllAsync(ids);
        set.expireAsync(Duration.ofMinutes(30));
        batch.execute();
    }

    /** 变更事务持有房间锁，删除后并发回填必须等到提交或回滚。 */
    void invalidate(String room) {
        redis.getKeys().delete(key(room));
    }
}
