package com.voice.room.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.JsonUtils;
import com.voice.infrastructure.redis.RedisScripts;
import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.room.enums.RoomMemberOp;
import com.voice.room.enums.RoomMemberReply;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomMemberListView;
import com.voice.room.model.RoomSessionView;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.user.enums.AccountType;
import com.voice.user.manager.LoginSessions;
import com.voice.user.service.UserPresenceService;
import jakarta.annotation.Resource;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 房间 Redis 索引和 Lua 协议。用户索引与房间放在同一槽，切房原子完成。
 *
 * @author scx
 */
@Component
class RoomMemberStore {
    /** 和长连接续期共用的键前缀。花括号保证同槽。 */
    static final String BASE = RoomRedisKeys.BASE;
    /** 回收旧实例遗留的空房索引。 */
    private static final String PRUNE_SCRIPT = RedisScripts.load("room/prune.lua");

    /** 房间续期独立核对登录和房间号，避免切房后的旧心跳延长新会话。 */
    private static final String HEARTBEAT_SCRIPT = RedisScripts.load("room/heartbeat.lua");

    /** 进房确认窗口，毫秒。 */
    @Value("${voice.room.confirm-ttl-ms:30000}")
    private int confirmTtl = 30000;
    /** 成员心跳有效期，毫秒。 */
    @Value("${voice.room.member-ttl-ms:90000}")
    private int memberTtl = 90000;
    /** 进房幂等记录有效期，秒。 */
    @Value("${voice.room.request-ttl-seconds:300}")
    private int requestTtl = 300;
    /** 单次过期处理上限。 */
    @Value("${voice.room.cleanup-batch:200}")
    private int batch = 200;
    /** 在线状态连接。 */
    @Resource
    private RedissonClient redis;
    /** 复用现有跨实例推送频道。 */
    @Resource
    private UserPresenceService presence;
    /** 仅在存储边界解析脚本返回值。 */
    @Resource
    private ObjectMapper json;

    /**
     * 未确认的会话及其他设备的会话不对当前登录返回。
     */
    String currentRoomNo(String userId, String loginSessionId) {
        Map<String, String> values = redis.<String, String>getMap(RoomRedisKeys.user(userId))
                .getAll(Set.of("login", "joined", "room"));
        // login 对不上说明是别的设备或已切换会话。
        return loginSessionId.equals(values.get("login")) && values.containsKey("joined") ? values.get("room") : null;
    }

    /** 与确认进房共用成员有效期，原子更新全局清理索引和房间人数索引。 */
    boolean heartbeat(String roomNo, String userId, String loginSessionId) {
        Long result = RedisScripts.number(redis, HEARTBEAT_SCRIPT, List.of(BASE),
                userId, loginSessionId, Integer.toString(Math.max(1, memberTtl)), roomNo);
        return Long.valueOf(1L).equals(result);
    }

    /** 判断房主缓存是否可用。 */
    boolean ownerReady(String roomNo) {
        return redis.getBucket(RoomRedisKeys.owner(roomNo)).isExists();
    }

    /** 判断新申请使用的准入方式是否可用。 */
    boolean accessReady(String roomNo) {
        return redis.getBucket(RoomRedisKeys.access(roomNo)).isExists();
    }

    /** 用初始化标记区分空名单与未加载的名单。 */
    boolean adminsReady(String roomNo) {
        return redis.getSet(RoomRedisKeys.admins(roomNo)).contains("ready");
    }

    /** 在房间行锁内回填房主用户号。 */
    void cacheOwner(String roomNo, String owner) {
        redis.<String>getBucket(RoomRedisKeys.owner(roomNo)).set(owner);
    }

    /** 在房间行锁内回填准入方式。 */
    void cacheAccess(String roomNo, String access) {
        redis.<String>getBucket(RoomRedisKeys.access(roomNo)).set(access);
    }

    /** 切换公开房和密码房时仅清除准入方式。 */
    void invalidateAccess(String roomNo) {
        redis.getKeys().delete(RoomRedisKeys.access(roomNo));
    }

    /** 持有房间行锁时一次写入管理员名单和初始化标记。 */
    void cacheAdmins(String roomNo, List<String> admins) {
        List<String> values = new ArrayList<>(admins);
        values.add("ready");
        invalidateAdmins(roomNo);
        redis.<String>getSet(RoomRedisKeys.admins(roomNo)).addAll(values);
    }

    /** 清除指定房间的管理员快照。 */
    void invalidateAdmins(String roomNo) {
        redis.getKeys().delete(RoomRedisKeys.admins(roomNo));
    }

    /**
     * 同一时刻核对成员存在且尚未超时。
     */
    boolean online(String roomNo, String targetUserId) {
        try {
            return new RoomSnapshots(redis).online(roomNo, targetUserId);
        } catch (RedisException ex) {
            throw unavailable("online", ex);
        }
    }

    /**
     * 申请进房或续签。会话编号和声网 uid 由调用方生成。
     */
    RoomSessionView join(String roomNo, RoomSessionCommand command, String sessionId, String rtcUid, String requestId) {
        return join(roomNo, command, sessionId, rtcUid, requestId, "");
    }

    /** 脚本仅接收密码校验结论，准入失败不会替换当前会话。 */
    RoomSessionView join(String roomNo, RoomSessionCommand command, String sessionId, String rtcUid,
                         String requestId, String proof) {
        RoomRole role = AccountType.GUEST.matches(command.accountType()) ? RoomRole.GUEST : RoomRole.MEMBER;
        // 重试时可能复用已有会话，签发凭证必须使用脚本返回的声网编号。
        String result = run(RoomMemberOp.JOIN, channel(), roomNo, command.userId(), command.loginSessionId(),
                sessionId, role.name(), rtcUid, requestId == null ? "" : requestId, proof,
                Integer.toString(Math.max(1, confirmTtl)), Integer.toString(Math.max(1, requestTtl)));
        if (RoomMemberReply.INVALID.matches(result)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "进房请求已失效");
        }
        // 同一脚本还会返回状态码，只有成功分支才按会话 JSON 解码。
        return JsonUtils.readRequired(json, result, RoomSessionView.class);
    }

    /**
     * 确认当前会话并计入在线人数。
     */
    RoomSessionView confirm(String roomNo, RoomSessionCommand command, String sessionId) {
        RoomRole role = AccountType.GUEST.matches(command.accountType()) ? RoomRole.GUEST : RoomRole.MEMBER;
        String result = run(RoomMemberOp.CONFIRM, channel(), roomNo, command.userId(), command.loginSessionId(),
                sessionId, role.name(), Integer.toString(Math.max(1, memberTtl)));
        if (RoomMemberReply.INVALID.matches(result)) {
            throw new BizException(ErrorCode.ROOM_SESSION_EXPIRED);
        }
        return JsonUtils.readRequired(json, result, RoomSessionView.class);
    }

    /**
     * 查询当前登录会话已确认的房间。未确认时返回空。
     */
    RoomSessionView current(String roomNo, RoomSessionCommand command) {
        return readSession(roomNo, command, null);
    }

    /** 必须指定待核对的房间会话，不能退化成查询当前房间。 */
    RoomSessionView verify(String roomNo, RoomSessionCommand command) {
        String sid = command.sessionId();
        if (sid == null || sid.isBlank() || sid.length() > 64) {
            throw new BizException(ErrorCode.BAD_REQUEST, "缺少或无效的房间会话编号");
        }
        // 业务请求必须匹配指定会话，不能只凭用户当前在线就放行。
        return readSession(roomNo, command, sid);
    }

    /** 恢复和校验共享只读快照，过期会话交给心跳清理任务回收。 */
    private RoomSessionView readSession(String roomNo, RoomSessionCommand command, String expected) {
        try {
            return new RoomSessionReader(redis, json).read(roomNo, command, expected);
        } catch (RedisException ex) {
            throw unavailable("readSession", ex);
        }
    }

    /** 登录失效时同步退房。清理失败仍由心跳过期机制兜底。 */
    @EventListener
    public void onLoginInvalidated(LoginSessions.Invalidated event) {
        try {
            // 用户可能已经换房，原登录编号由脚本原子比对。
            run(RoomMemberOp.INVALIDATE_LOGIN, channel(), event.userId(), event.sessionId());
        } catch (RedisException | BizException ex) {
            LoggerFactory.getLogger(RoomMemberStore.class).warn("登录失效退房失败，等待心跳清理", ex);
        }
    }

    /**
     * 旧会话迟到的退出请求不会删除新会话。
     */
    void leave(RoomSessionCommand command) {
        run(RoomMemberOp.LEAVE, channel(), command.roomNo(), command.userId(), command.loginSessionId(),
                command.sessionId());
    }

    /**
     * 在线成员名单。按偏移读取。
     */
    RoomMemberListView members(String roomNo, long offset, int limit) {
        return readRoster(roomNo, offset, limit, false);
    }

    /** 一次读取本页房间的在线人数和头像候选，不加载整份名单或回填权限缓存。 */
    List<RoomOnlinePreview> previews(List<String> roomNos) {
        return preview(roomNos, false);
    }

    /** 随机起点与按房间号绕回由 Java 处理，快照只查询本批候选。 */
    List<RoomOnlinePreview> onlineRooms(String start, String after, int limit) {
        try {
            return preview(RoomOnlineIndex.page(redis, start, after, limit), true);
        } catch (RedisException ex) {
            throw unavailable("onlineRooms", ex);
        }
    }

    /** 批量读取预览，仅出现空房时才需要原子复核并清理在线索引。 */
    private List<RoomOnlinePreview> preview(List<String> rooms, boolean onlineOnly) {
        if (rooms.isEmpty()) {
            return List.of();
        }
        try {
            var rows = new RoomSnapshots(redis).previews(rooms, onlineOnly);
            if (onlineOnly) {
                String[] empty = rows.stream().filter(row -> row.onlineCount() == 0)
                        .map(RoomOnlinePreview::roomNo).toArray(String[]::new);
                if (empty.length > 0) {
                    execute("prune", PRUNE_SCRIPT, empty);
                }
            }
            return rows;
        } catch (RedisException ex) {
            throw unavailable("previews", ex);
        }
    }

    /** 管理员名单不分页，包含离线账号。 */
    RoomMemberListView admins(String roomNo) {
        return readRoster(roomNo, 0, 0, true);
    }

    /** 名单读取与其他房间操作共用存储异常语义。 */
    private RoomMemberListView readRoster(String roomNo, long offset, int limit, boolean adminsOnly) {
        try {
            return new RoomRoster(redis, roomNo).read(offset, limit, adminsOnly);
        } catch (RedisException ex) {
            throw unavailable("roster", ex);
        }
    }

    /**
     * 通知房间内成员刷新目标身份。
     */
    void notifyRole(String roomNo, String targetUserId, RoomRole role) {
        run(RoomMemberOp.ADMIN, channel(), roomNo, targetUserId, role.name());
    }

    /**
     * 房间解散后拒绝旧会话确认。
     */
    void close(String roomNo) {
        String state;
        do {
            // 每批释放 Redis 执行权，避免大房间一次遍历阻塞其他用户。
            state = run(RoomMemberOp.CLOSE, channel(), roomNo, Integer.toString(Math.clamp(batch, 1, 1000)));
        } while ("more".equals(state));
    }

    /**
     * 单次限量处理过期心跳，避免阻塞其他房间。
     */
    void cleanup() {
        // 用时间和批次数双重限制追赶速度，给其他 Redis 请求留出执行机会。
        long start = System.nanoTime();
        for (int i = 0; i < 10 && System.nanoTime() - start < 100_000_000L; i++) {
            if (!expireBatch()) {
                return;
            }
        }
        LoggerFactory.getLogger(RoomMemberStore.class).warn("房间心跳清理达到预算，下一轮继续");
    }

    /** 有界选取心跳到期候选，脚本只负责复核并原子退房。 */
    private boolean expireBatch() {
        int limit = Math.clamp(batch, 1, 1000);
        try {
            var due = redis.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT)
                    .valueRange(Double.NEGATIVE_INFINITY, true, new RoomSnapshots(redis).now(), true, 0, limit);
            if (!due.isEmpty()) {
                List<String> args = new ArrayList<>(due.size() + 1);
                args.add(channel());
                args.addAll(due);
                run(RoomMemberOp.EXPIRE, args.toArray(String[]::new));
            }
            return due.size() == limit;
        } catch (RedisException ex) {
            throw unavailable("expire", ex);
        }
    }

    /** 各操作只提交自己需要的参数，广播频道固定在首位。 */
    private String run(RoomMemberOp op, String... args) {
        return execute(op.code(), op.script(), args);
    }

    /** 与长连接服务共享同一环境的房间事件频道。 */
    private String channel() {
        return RoomRedisKeys.channel(presence.pushChannel());
    }

    /** 房间脚本统一使用同槽前缀和错误码，日志不包含房间成员及会话参数。 */
    private String execute(String operation, String script, String... args) {
        try {
            return RoomMemberReply.checked(RedisScripts.text(redis, script, List.of(BASE), args));
        } catch (RedisException ex) {
            throw unavailable(operation, ex);
        }
    }

    /** 日志只记录操作与异常类型，避免输出请求参数。 */
    private static BizException unavailable(String operation, RedisException ex) {
        LoggerFactory.getLogger(RoomMemberStore.class).warn("房间存储不可用 op={} type={}", operation, ex.getClass().getSimpleName());
        return new BizException(ErrorCode.ROOM_UNAVAILABLE, ErrorCode.ROOM_UNAVAILABLE.message(), ex);
    }
}
