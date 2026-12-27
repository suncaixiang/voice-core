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

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 维护登录对应的房间会话，负责准入、确认、心跳、读取和退出。
 *
 * @author scx
 */
@Component
class RoomSessionStore {
    /** 仅在心跳遇到缓存缺失时回填。 */
    @jakarta.annotation.Resource
    private RoomBlacklistStore blacklist;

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
        String[] args = {userId, loginSessionId, Integer.toString(Math.max(1, memberTtl)), roomNo};
        Long result = RedisScripts.number(redis, HEARTBEAT_SCRIPT, List.of(RoomRedisKeys.BASE), args);
        // 只有本房有效会话且缓存缺失才回填，普通心跳只执行一次脚本。
        if (Long.valueOf(-1).equals(result) && !blacklist.blocked(roomNo, userId)) {
            result = RedisScripts.number(redis, HEARTBEAT_SCRIPT, List.of(RoomRedisKeys.BASE), args);
        }
        return Long.valueOf(1L).equals(result);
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
        String result = RoomScripts.run(redis, RoomMemberOp.JOIN, channel(), roomNo, command.userId(), command.loginSessionId(),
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
        String result = RoomScripts.run(redis, RoomMemberOp.CONFIRM, channel(), roomNo, command.userId(), command.loginSessionId(),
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
            throw RoomScripts.unavailable("readSession", ex);
        }
    }

    /** 登录失效时同步退房。清理失败仍由心跳过期机制兜底。 */
    @EventListener
    public void onLoginInvalidated(LoginSessions.Invalidated event) {
        try {
            leaveByLoginSession(event.userId(), event.sessionId());
        } catch (RedisException | BizException ex) {
            LoggerFactory.getLogger(RoomSessionStore.class).warn("登录失效退房失败，等待心跳清理", ex);
        }
    }

    /** 转正要求退房成功，清理失败只允许由登录失效监听器自行兜底。 */
    void leaveByLoginSession(String userId, String loginSessionId) {
        // 脚本同时检查原登录编号，不能先按已确认房间查询，否则会漏掉待确认申请。
        String result = RoomScripts.run(redis, RoomMemberOp.LEAVE_BY_LOGIN_SESSION, channel(), userId, loginSessionId);
        if (!RoomMemberReply.OK.matches(result)) {
            throw new BizException(ErrorCode.ROOM_UNAVAILABLE);
        }
    }

    /**
     * 旧会话迟到的退出请求不会删除新会话。
     */
    void leave(RoomSessionCommand command) {
        RoomScripts.run(redis, RoomMemberOp.LEAVE, channel(), command.roomNo(), command.userId(), command.loginSessionId(),
                command.sessionId());
    }

    /** 与长连接服务共享同一环境的房间事件频道。 */
    private String channel() {
        return RoomRedisKeys.channel(presence.pushChannel());
    }
}
