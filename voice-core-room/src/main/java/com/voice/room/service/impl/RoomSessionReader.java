package com.voice.room.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.JsonUtils;
import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomSessionView;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.user.enums.AccountType;
import org.redisson.api.BatchOptions;
import org.redisson.api.RedissonClient;

import java.util.Map;
import java.util.Set;

/**
 * 在同一原子批次取得房间会话、成员关系和实时权限，查询不更新在线状态。
 *
 * @author scx
 */
final class RoomSessionReader {
    /** 房间索引与心跳共用的客户端。 */
    private final RedissonClient redis;
    /** 读取已确认成员的会话编号。 */
    private final ObjectMapper json;

    /** 沿用房间存储的字符串编码和 JSON 映射。 */
    RoomSessionReader(RedissonClient redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
    }

    /** 指定会话校验失败时报错，恢复当前房间时允许没有已确认会话。 */
    RoomSessionView read(String room, RoomSessionCommand command, String expected) {
        String uid = command.userId();
        var batch = redis.createBatch(BatchOptions.defaults().executionMode(BatchOptions.ExecutionMode.IN_MEMORY_ATOMIC));
        // 已确认会话只复核身份和解散标记，准入方式变更不影响续签。
        var owner = batch.<String>getBucket(RoomRedisKeys.owner(room)).getAsync();
        var closed = batch.getBucket(RoomRedisKeys.closed(room)).isExistsAsync();
        var user = batch.<String, String>getMap(RoomRedisKeys.user(uid))
                .getAllAsync(Set.of("room", "login", "sid", "joined", "rtc"));
        var admins = batch.<String>getSet(RoomRedisKeys.admins(room));
        var ready = admins.containsAsync("ready");
        var admin = admins.containsAsync(uid);
        // 与会话读取保持同一原子快照，禁止清理完成前的旧会话借续签再次取到 RTC 凭证。
        var blacklist = batch.<String>getSet(RoomBlacklistStore.key(room));
        var allowedState = blacklist.containsEachAsync(java.util.List.of("ready", uid, RoomRedisKeys.ownerBlock(uid)));
        var members = batch.<String, String>getMap(RoomRedisKeys.members(room));
        var member = members.getAsync(uid);
        var count = members.sizeAsync();
        var version = batch.<String>getBucket(RoomRedisKeys.BASE + room + ":version").getAsync();
        var deadline = batch.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT).getScoreAsync(uid);
        batch.execute();
        if (closed.join()) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        requireAllowed(allowedState.join(), uid);
        // 读取后的服务端时间作为截止点，避免已过期的快照继续授权。
        var state = user.join();
        boolean valid = matches(room, command, state, expected, deadline.join(), member.join());
        if (!valid && expected != null) {
            throw new BizException(ErrorCode.ROOM_SESSION_EXPIRED);
        }
        RoomRole role = role(owner.join(), ready.join(), admin.join(), command);
        if (!valid) {
            return null;
        }
        return new RoomSessionView(room, state.get("sid"), role, true, count.join(),
                version.join() == null ? 0L : Long.parseLong(version.join()), Integer.parseInt(state.get("rtc")),
                null, null, null, null);
    }

    /** 丢失缓存先回填，明确拉黑直接拒绝。 */
    private static void requireAllowed(java.util.List<String> state, String uid) {
        if (!state.contains("ready")) {
            throw new BizException(ErrorCode.BUSY);
        }
        if (state.contains(uid)) {
            throw new BizException(ErrorCode.ROOM_BLACKLISTED);
        }
        if (state.contains(RoomRedisKeys.ownerBlock(uid))) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
    }

    /** 同时核对登录、已确认标记和名单内的会话，防止切房或重连后的旧请求通过。 */
    private boolean matches(String room, RoomSessionCommand command, Map<String, String> state,
                            String expected, Double deadline, String member) {
        if (!room.equals(state.get("room")) || !command.loginSessionId().equals(state.get("login"))
                || !state.containsKey("joined") || !active(deadline)) {
            return false;
        }
        String sid = state.get("sid");
        if (sid == null || member == null || (expected != null && !expected.equals(sid))) {
            return false;
        }
        return sid.equals(JsonUtils.readRequired(json, member, JsonNode.class).path("sessionId").textValue());
    }

    /** 失效心跳不能继续授权，回收交给定时清理任务。 */
    private boolean active(Double deadline) {
        return deadline != null && deadline > new RoomSnapshots(redis).now();
    }

    /** 角色缓存不完整时由快照入口回填，避免误判为普通成员。 */
    private static RoomRole role(String owner, boolean ready, boolean admin, RoomSessionCommand command) {
        if (owner == null || !ready) {
            throw new BizException(ErrorCode.BUSY);
        }
        if (command.userId().equals(owner)) {
            return RoomRole.OWNER;
        }
        if (admin) {
            return RoomRole.ADMIN;
        }
        return AccountType.GUEST.matches(command.accountType()) ? RoomRole.GUEST : RoomRole.MEMBER;
    }
}
