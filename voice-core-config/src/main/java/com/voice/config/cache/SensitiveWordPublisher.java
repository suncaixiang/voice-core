package com.voice.config.cache;

import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

/**
 * 词库刷新后只发布变更信号，不在频道里传输词表。
 *
 * @author scx
 */
@Component
public class SensitiveWordPublisher {
    /** 每个 WebSocket 实例独立订阅，使用本机连接广播。 */
    public static final String CHANNEL = "{presence}:sensitive-words";
    /** 与词库缓存共用的 Redis 连接。 */
    private final RedissonClient redis;

    /** 注入共用连接。 */
    public SensitiveWordPublisher(RedissonClient redis) {
        this.redis = redis;
    }

    /** 发布失败由缓存失效回调负责重试。 */
    void changed() {
        redis.getTopic(CHANNEL).publish(SensitiveWordCache.KEY);
    }
}
