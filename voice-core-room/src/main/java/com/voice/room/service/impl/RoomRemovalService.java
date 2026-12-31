package com.voice.room.service.impl;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import com.voice.room.dao.RoomEventTaskMapper;
import com.voice.room.dataobject.RoomEventTaskDO;
import com.voice.room.enums.RoomEventType;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomRevocationReady;
import com.voice.common.transaction.AfterCommit;
import com.voice.common.text.AppClock;
import com.voice.infrastructure.redis.RedisScripts;
import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.user.service.UserPresenceService;
import org.redisson.api.RedissonClient;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.TaskExecutor;
import java.util.List;

/**
 * 只清理拉黑时的房间会话，解除关系和补偿不会影响后续会话。
 *
 * @author scx
 */
@Service
public class RoomRemovalService {
    /** 会话清理任务。 */
    @Resource
    private RoomEventTaskMapper tasks;
    /** 在线会话。 */
    @Resource
    private RedissonClient redis;
    /** 消息频道。 */
    @Resource
    private UserPresenceService presence;
    /** 唤醒声网撤权。 */
    @Resource
    private ApplicationEventPublisher events;

    /** 提交后优先执行清理，数据库收尾交给异步线程。 */
    @Resource(name = "roomEventWorker")
    private TaskExecutor worker;
    /** 在同一脚本中复核房间和原会话、移除成员并广播。 */
    private static final String BLOCK = RedisScripts.load("room/blacklist.lua");

    /** 在拉黑事务内登记原会话摘要，禁止将用户原始凭证写入任务。 */
    void enqueue(String room, String user, String sid, RoomEventType type) {
        var task = new RoomEventTaskDO();
        task.setRoomNo(room);
        task.setUserId(user);
        task.setSessionDigest(digest(sid));
        task.setEventType(type.name());
        task.setRetryAt(AppClock.now().plusSeconds(5));
        tasks.insert(task);
        // 不在提交回调里再拿连接。清理或线程池失败时保留数据库任务。
        AfterCommit.recoverable(() -> {
            evict(task, sid);
            worker.execute(() -> tasks.complete(task.getId(), type));
        }, ex -> org.slf4j.LoggerFactory.getLogger(getClass()).warn("退房待补偿 id={} type={}",
                        task.getId(), ex.getClass().getSimpleName()));
    }

    /** 先完成已提交的强制退房；失败时不能放开准入，否则原会话可能复活。 */
    void finishPending(String room, String user) {
        for (var type : List.of(RoomEventType.ROOM_BLACKLISTED, RoomEventType.ROOM_FORCED_LEAVE)) {
            for (var task : tasks.listByUserAndType(room, user, type)) {
                evictOriginal(task);
                tasks.complete(task.getId(), type);
            }
        }
    }

    /** 仅当当前会话仍与原摘要一致时重试，切房或新会话直接结束旧任务。 */
    void evictOriginal(RoomEventTaskDO task) {
        String sid = redis.<String, String>getMap(RoomRedisKeys.user(task.getUserId())).get("sid");
        if (sid != null && task.getSessionDigest().equals(digest(sid))) {
            evict(task, sid);
        }
    }

    /** 脚本再次校验会话，消除读取摘要后用户切房的时间差。 */
    private void evict(RoomEventTaskDO task, String sid) {
        String direct = presence.pushChannel();
        String revocation = RedisScripts.text(redis, BLOCK, List.of(RoomRedisKeys.BASE),
                RoomRedisKeys.channel(direct), task.getRoomNo(), task.getUserId(), direct,
                task.isFormerAdmin() ? RoomRole.ADMIN.name() : "", sid, task.getEventType());
        if (revocation != null && !revocation.isEmpty()) {
            events.publishEvent(new RoomRevocationReady(revocation));
        }
    }

    /** 仅用于跨事务匹配原会话。 */
    private static String digest(String sid) {
        try {
            byte[] bytes = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(sid.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(bytes);
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
