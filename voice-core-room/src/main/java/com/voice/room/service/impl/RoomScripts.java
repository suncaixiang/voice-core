package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.redis.RedisScripts;
import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.room.enums.RoomMemberOp;
import com.voice.room.enums.RoomMemberReply;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * 统一执行房间原子脚本和映射 Redis 异常，业务判断由调用方负责。
 *
 * @author scx
 */
final class RoomScripts {
    private RoomScripts() {
    }

    /** 各操作只提交自己需要的参数，广播频道固定在首位。 */
    static String run(RedissonClient redis, RoomMemberOp op, String... args) {
        return execute(redis, op.code(), op.script(), args);
    }

    /** 房间脚本统一使用同槽前缀和错误码，日志不包含房间成员及会话参数。 */
    static String execute(RedissonClient redis, String operation, String script, String... args) {
        try {
            return RoomMemberReply.checked(RedisScripts.text(redis, script, List.of(RoomRedisKeys.BASE), args));
        } catch (RedisException ex) {
            throw unavailable(operation, ex);
        }
    }

    /** 日志只记录操作与异常类型，避免输出请求参数。 */
    static BizException unavailable(String operation, RedisException ex) {
        LoggerFactory.getLogger(RoomScripts.class).warn("房间存储不可用 op={} type={}", operation, ex.getClass().getSimpleName());
        return new BizException(ErrorCode.ROOM_UNAVAILABLE, ErrorCode.ROOM_UNAVAILABLE.message(), ex);
    }
}
