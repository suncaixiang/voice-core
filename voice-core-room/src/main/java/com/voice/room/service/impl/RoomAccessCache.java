package com.voice.room.service.impl;

import com.voice.infrastructure.redis.RoomRedisKeys;
import jakarta.annotation.Resource;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

/**
 * 管理房间准入方式缓存，密码和失败次数由密码服务维护。
 *
 * @author scx
 */
@Component
class RoomAccessCache {
    /** 在线状态连接。 */
    @Resource
    private RedissonClient redis;

    /** 判断新申请使用的准入方式是否可用。 */
    boolean accessReady(String roomNo) {
        return redis.getBucket(RoomRedisKeys.access(roomNo)).isExists();
    }

    /** 在房间行锁内回填准入方式。 */
    void cacheAccess(String roomNo, String access) {
        redis.<String>getBucket(RoomRedisKeys.access(roomNo)).set(access);
    }

    /** 切换公开房和密码房时仅清除准入方式。 */
    void invalidateAccess(String roomNo) {
        redis.getKeys().delete(RoomRedisKeys.access(roomNo));
    }
}
