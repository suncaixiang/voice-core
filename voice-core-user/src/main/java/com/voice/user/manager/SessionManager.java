package com.voice.user.manager;

import jakarta.annotation.Resource;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.redis.DistributedLockExecutor;
import java.util.function.Supplier;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

/**
 * 游客登录、转正与注销共用设备锁。登录会话本身在 LoginSessions 里。
 *
 * @author scx
 */
@Component
public class SessionManager {
    /** 注册互斥锁与业务数据共用客户端。 */
    @Resource
    private RedissonClient redis;

    /** 同设备游客登录、转正和注销不能交错，争用时保留原有繁忙错误。 */
    public <T> T withGuestLock(String deviceId, Supplier<T> registration) {
        // 不等待其他注册请求，避免同一设备同时创建多个游客。
        return DistributedLockExecutor.tryExecute(redis, lockKey(deviceId), registration, () -> {
            throw new BizException(ErrorCode.BUSY);
        });
    }

    /** 不同设备独立注册。 */
    private static String lockKey(String deviceId) {
        return "user:guest-lock:" + deviceId;
    }
}
