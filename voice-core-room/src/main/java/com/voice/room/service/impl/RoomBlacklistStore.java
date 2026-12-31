package com.voice.room.service.impl;

import com.voice.user.dao.UserBlacklistMapper;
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
    /** 房主主动发起的个人拉黑。 */
    @jakarta.annotation.Resource
    private UserBlacklistMapper personal;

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
        return RoomRedisKeys.blacklist(room);
    }

    /** 黑名单优先于密码检查，避免改变失败计数。 */
    void requireAllowed(String room, String user) {
        var denial = denial(room, user);
        if (denial != null) {
            throw new BizException(denial);
        }
    }

    /** 房外只返回能否查看，不暴露具体原因。 */
    boolean blocked(String room, String user) {
        return denial(room, user) != null;
    }

    /** 同一房间集合区分独立名单，房间拉黑优先返回原错误码。 */
    private ErrorCode denial(String room, String user) {
        RSet<String> members = redis.getSet(key(room));
        var fields = List.of(READY, user, RoomRedisKeys.ownerBlock(user));
        var hits = members.containsEach(fields);
        if (!hits.contains(READY)) {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                return transactionDenial(room, user);
            }
            ensureLoaded(room, members);
            hits = members.containsEach(fields);
            if (!hits.contains(READY)) {
                throw new BizException(ErrorCode.BUSY);
            }
        }
        if (hits.contains(user)) {
            return ErrorCode.ROOM_BLACKLISTED;
        }
        return hits.contains(RoomRedisKeys.ownerBlock(user)) ? ErrorCode.ROOM_PERMISSION_DENIED : null;
    }

    /** 事务内不能等待其他回填者持有同一房间锁，也不能把未提交的变更发布到 Redis。 */
    private ErrorCode transactionDenial(String room, String user) {
        if (blocks.contains(room, user)) {
            return ErrorCode.ROOM_BLACKLISTED;
        }
        var row = rooms.getByRoomNo(room);
        return row != null && personal.contains(row.getOwnerUserId(), user) ? ErrorCode.ROOM_PERMISSION_DENIED : null;
    }

    /** 重连只回填房间名单，具体用户的权限与路由快照一起读取。 */
    void ensureLoaded(String room) {
        ensureLoaded(room, redis.getSet(key(room)));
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
        for (String user : personal.targets(row.getOwnerUserId())) {
            ids.add(RoomRedisKeys.ownerBlock(user));
        }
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
