package com.voice.user.service.impl;

import com.voice.common.text.AppClock;
import com.voice.infrastructure.config.VoiceProperties;
import com.voice.infrastructure.redis.RedisScripts;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.manager.LoginSessions;
import com.voice.user.manager.PresenceStore;
import com.voice.common.api.PageResult;
import com.voice.user.model.OnlineUserView;
import com.voice.user.model.PresenceConnectResult;
import com.voice.user.model.PresenceDisconnectResult;
import com.voice.user.model.PresenceHeartbeatResult;
import com.voice.user.model.PresenceKickNotice;
import com.voice.user.service.UserPresenceService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 用 Redis 记录连接，用 MySQL 只写上线和下线边沿。
 *
 * @author scx
 */
@Service
public class UserPresenceServiceImpl implements UserPresenceService {
    /** 与进房确认共用心跳有效期。 */
    @org.springframework.beans.factory.annotation.Value("${voice.room.member-ttl-ms:90000}")
    private long memberTtl = 90000L;
    /** Redis。 */
    @Resource
    private RedissonClient redis;
    /** 心跳、有效期和键前缀。 */
    @Resource
    private VoiceProperties properties;
    /** 核对当前登录会话。 */
    @Resource
    private LoginSessions loginSessions;
    /** 写最近上线和最近下线时间。 */
    @Resource
    private UserAccountMapper accounts;
    /** 全站名单的游标、账号可见性和展示资料。 */
    @Resource
    private OnlineUserListSupport onlineList;
    /** 在线状态 Redis。 */
    private PresenceStore store;
    /** 只续期同一登录会话已确认且未过期的房间。 */
    private static final String ROOM_BEAT = RedisScripts.load("presence/room-heartbeat.lua");

    /**
     * 装载在线状态 Redis。
     */
    @PostConstruct
    public void init() {
        store = new PresenceStore(redis, properties, loginSessions);
    }

    @Override
    public PresenceConnectResult connect(String userId, String sessionId, String instanceId) {
        PresenceConnectResult connected = store.connect(userId, sessionId, instanceId);
        // 只有从离线变成在线才写最近上线，重连同一账号不刷新这个时间。
        if (connected.becameOnline()) {
            accounts.updateLastOnlineAt(userId, AppClock.now());
        }
        return connected;
    }

    @Override
    public PresenceHeartbeatResult heartbeat(String userId, String sessionId, String connectionId) {
        PresenceHeartbeatResult result = store.heartbeat(userId, sessionId, connectionId);
        if (result.accepted() && result.roomJoined()) {
            RedisScripts.number(redis, ROOM_BEAT, List.of(com.voice.infrastructure.redis.RoomRedisKeys.BASE), userId, sessionId, Long.toString(memberTtl));
        }
        return result;
    }

    @Override
    public PresenceDisconnectResult disconnect(String userId, String sessionId, String connectionId) {
        PresenceDisconnectResult gone = store.disconnect(userId, connectionId);
        // 还有别的连接时人仍在线，不把最近下线提前写成现在。
        if (gone.becameOffline()) {
            accounts.updateLastOfflineAt(userId, AppClock.now());
        }
        return gone;
    }

    @Override
    public boolean isOnline(String userId) {
        return Boolean.TRUE.equals(batchIsOnline(List.of(userId)).get(userId));
    }

    @Override
    public Map<String, Boolean> batchIsOnline(Collection<String> userIds) {
        return store.batchIsOnline(userIds);
    }

    @Override
    public long countOnlineUsers() {
        return store.countOnlineUsers();
    }

    @Override
    public PageResult<OnlineUserView> onlineUsers(String viewer, String viewerStatus, String cursor, Integer size) {
        // 在线判定和心跳复用相同的 Redis 前缀，避免误读其他环境的名单。
        return onlineList.list(store, viewer, viewerStatus, cursor, size);
    }

    @Override
    public List<String> listOnlineUserIds(long offset, int limit) {
        return store.listOnlineUserIds(offset, limit);
    }

    @Override
    public void invalidateByLogout(String userId) {
        invalidate(userId, "", PresenceKickNotice.LOGOUT);
    }

    @Override
    public void invalidateByReplace(String userId, String newSessionId) {
        invalidate(userId, newSessionId, PresenceKickNotice.REPLACED);
    }

    @Override
    public List<String> cleanupExpired() {
        var config = properties.getPresence();
        int limit = Math.clamp(config.getCleanupBatchSize(), 1, 1000);
        int batches = Math.max(1, config.getCleanupMaxBatches());
        long budget = TimeUnit.MILLISECONDS.toNanos(Math.max(1L, config.getCleanupBudgetMs()));
        long start = System.nanoTime();
        List<String> offline = new ArrayList<>();
        for (int i = 0; i < batches; i++) {
            // 每批单独取截止时间并及时落库，防止后续批次失败丢失已处理结果。
            var cutoff = AppClock.now();
            var batch = store.cleanupExpired(limit);
            List<String> ids = batch.offline();
            for (int offset = 0; offset < ids.size(); offset += 500) {
                accounts.updateOfflineBatch(ids.subList(offset, Math.min(offset + 500, ids.size())), cutoff);
            }
            offline.addAll(ids);
            // 预算限制下一批启动，不中断正在执行的脚本或数据库更新。
            if (batch.scanned() < limit || System.nanoTime() - start >= budget) {
                break;
            }
        }
        return offline;
    }

    @Override
    public String kickChannel() {
        return store.kickChannel();
    }

    @Override
    public String pushChannel() {
        return store.pushChannel();
    }

    /**
     * 只发 Redis，不改 TTL，也不踢人。
     */
    @Override
    public void publishPush(String payload) {
        store.publishPush(payload);
    }

    private void invalidate(String userId, String sessionId, String reason) {
        // 只在清理导致最后一条有效连接消失时写最近下线时间。
        if (store.invalidate(userId, sessionId, reason)) {
            accounts.updateLastOfflineAt(userId, AppClock.now());
        }
    }
}
