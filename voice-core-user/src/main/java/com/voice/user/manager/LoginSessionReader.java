package com.voice.user.manager;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import org.redisson.api.BatchOptions;
import org.redisson.api.RedissonClient;

import java.time.Clock;
import java.util.Map;
import java.util.Set;

/**
 * 只读认证访问令牌，校验当前令牌或轮换宽限期内的上一枚令牌。
 *
 * @author scx
 */
final class LoginSessionReader {
    /** 仅查询认证字段，不读取设备资料和刷新令牌。 */
    private static final Set<String> FIELDS = Set.of("userId", "currentAccessTokenHash", "previousAccessTokenHash",
            "accessExpiresAt", "previousAccessExpiresAt", "sessionExpiresAt");

    private LoginSessionReader() {
    }

    /** 首次查询只定位会话，以原子复核时的令牌归属为准。 */
    static LoginSessions.AuthenticatedSession read(RedissonClient redis, String prefix, String hash, Clock clock) {
        try {
            String access = prefix + "access:" + hash;
            String revoked = prefix + "revoked:" + hash;
            String id = redis.<String>getBucket(access).get();
            if (id == null || id.isEmpty()) {
                throw missing(redis.<String>getBucket(revoked).get());
            }
            return snapshot(redis, prefix, hash, id, clock);
        } catch (BizException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            // 存储故障和字段损坏均不能被当成凭证过期，也不记录令牌内容。
            throw new BizException(ErrorCode.AUTH_SERVICE_UNAVAILABLE, ErrorCode.AUTH_SERVICE_UNAVAILABLE.message(), ex);
        }
    }

    /** 在同一批次复核索引及对应会话，避免读到不同登录时期的数据。 */
    private static LoginSessions.AuthenticatedSession snapshot(RedissonClient redis, String prefix, String hash,
                                                              String id, Clock clock) {
        String access = prefix + "access:" + hash;
        String revoked = prefix + "revoked:" + hash;
        var batch = redis.createBatch(BatchOptions.defaults()
                .executionMode(BatchOptions.ExecutionMode.IN_MEMORY_ATOMIC));
        var mapping = batch.<String>getBucket(access).getAsync();
        var mark = batch.<String>getBucket(revoked).getAsync();
        var fields = batch.<String, String>getMap(prefix + "session:" + id).getAllAsync(FIELDS);
        batch.execute();
        // 初次定位后可能发生退出、刷新或顶号，不能使用已经失效的索引。
        if (!id.equals(mapping.join())) {
            throw missing(mark.join());
        }
        return validate(fields.join(), hash, id, clock.millis());
    }

    /** 区分主动撤销和自然过期。 */
    private static BizException missing(String mark) {
        return new BizException(mark == null || mark.isEmpty()
                ? ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED : ErrorCode.SESSION_REVOKED);
    }

    /** 会话和本枚令牌的有效期都必须覆盖当前时刻。 */
    private static LoginSessions.AuthenticatedSession validate(Map<String, String> fields, String hash, String id, long now) {
        if (fields.isEmpty()) {
            throw new BizException(ErrorCode.SESSION_REVOKED);
        }
        String expiry = expiryField(fields, hash);
        if (now >= Long.parseLong(fields.getOrDefault("sessionExpiresAt", "0"))
                || now >= Long.parseLong(fields.getOrDefault(expiry, "0"))) {
            throw new BizException(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED);
        }
        String userId = fields.get("userId");
        if (userId == null || userId.isBlank()) {
            throw new BizException(ErrorCode.AUTH_SERVICE_UNAVAILABLE);
        }
        return new LoginSessions.AuthenticatedSession(userId, id);
    }

    /** 仅上一枚凭证使用轮换宽限期，其他旧凭证立即失效。 */
    private static String expiryField(Map<String, String> fields, String hash) {
        if (hash.equals(fields.get("currentAccessTokenHash"))) {
            return "accessExpiresAt";
        }
        if (hash.equals(fields.get("previousAccessTokenHash"))) {
            return "previousAccessExpiresAt";
        }
        throw new BizException(ErrorCode.ACCESS_TOKEN_INVALID_OR_EXPIRED);
    }
}
