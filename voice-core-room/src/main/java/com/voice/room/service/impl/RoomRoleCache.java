package com.voice.room.service.impl;

import com.voice.infrastructure.redis.RoomRedisKeys;
import jakarta.annotation.Resource;
import org.redisson.api.BatchOptions;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 管理房主和管理员各自的缓存，管理员变更同时推进名单版本。
 *
 * @author scx
 */
@Component
class RoomRoleCache {
    /** 在线状态连接。 */
    @Resource
    private RedissonClient redis;

    /** 黑名单回填后先批量检查角色，避免每个等待者再锁一次房。 */
    boolean rolesReady(String roomNo) {
        var batch = redis.createBatch();
        var owner = batch.getBucket(RoomRedisKeys.owner(roomNo)).isExistsAsync();
        var admins = batch.<String>getSet(RoomRedisKeys.admins(roomNo)).containsAsync("ready");
        batch.execute();
        return owner.join() && admins.join();
    }

    /** 判断房主缓存是否可用。 */
    boolean ownerReady(String roomNo) {
        return redis.getBucket(RoomRedisKeys.owner(roomNo)).isExists();
    }

    /** 用初始化标记区分空名单与未加载的名单。 */
    boolean adminsReady(String roomNo) {
        return redis.getSet(RoomRedisKeys.admins(roomNo)).contains("ready");
    }

    /** 在房间行锁内回填房主用户号。 */
    void cacheOwner(String roomNo, String owner) {
        redis.<String>getBucket(RoomRedisKeys.owner(roomNo)).set(owner);
    }

    /** 持有房间行锁时一次写入管理员名单和初始化标记。 */
    void cacheAdmins(String roomNo, List<String> admins) {
        List<String> values = new ArrayList<>(admins);
        values.add("ready");
        // 缓存回填不改变成员顺序，不能令已有游标失效。
        var batch = redis.createBatch(BatchOptions.defaults().executionMode(BatchOptions.ExecutionMode.IN_MEMORY_ATOMIC));
        var set = batch.<String>getSet(RoomRedisKeys.admins(roomNo));
        set.deleteAsync();
        set.addAllAsync(values);
        batch.execute();
    }

    /** 清除指定房间的管理员快照。 */
    void invalidateAdmins(String roomNo) {
        // 角色已变更，清除名单时同步推进游标，不能等异步通知发出才失效。
        var batch = redis.createBatch(BatchOptions.defaults().executionMode(BatchOptions.ExecutionMode.IN_MEMORY_ATOMIC));
        batch.getSet(RoomRedisKeys.admins(roomNo)).deleteAsync();
        batch.getAtomicLong(RoomRedisKeys.BASE + roomNo + ":memberVersion").incrementAndGetAsync();
        batch.execute();
    }
}
