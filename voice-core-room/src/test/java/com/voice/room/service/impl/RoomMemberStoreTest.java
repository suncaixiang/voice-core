package com.voice.room.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.JsonUtils;
import com.voice.infrastructure.config.RedisConfig;
import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomMemberListView;
import com.voice.room.model.RoomSessionView;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.user.service.UserPresenceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.Mockito;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 验证 Redis 脚本输出与领域记录之间的字段约定。
 *
 * @author scx
 */
class RoomMemberStoreTest {
    /** 使用与脚本契约测试相同的字段映射配置。 */
    private final ObjectMapper json = new ObjectMapper();

    /** 脚本重试提示保留数字字段，避免前端解析错误文案。 */
    @Test
    void mapsPasswordErrors() {
        var user = new RoomSessionCommand("0123456", "12345678", "login", null, "REGULAR", "NORMAL");
        var wrong = storeReturning("incorrect:2");
        var locked = storeReturning("locked:3599");
        var error = assertThrows(com.voice.room.error.RoomPasswordException.class,
                () -> wrong.join("0123456", user, "sid", "123", null));
        assertEquals(2, error.hint().get("remainingAttempts"));
        var lock = assertThrows(com.voice.room.error.RoomPasswordException.class,
                () -> locked.join("0123456", user, "sid", "123", null));
        assertEquals(3599, lock.hint().get("retryAfterSeconds"));
    }

    /** 通过真实客户端核对字符串编码、成员索引和 Lua 返回协议。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void redissonSharesRoomStateWithLua() {
        var redis = localRedis();
        try {
            RoomMemberStore store = store(redis);
            var row = new RoomInfoDO();
            row.setOwnerUserId("12345678");
            row.setRoomNo("0123456");
            row.setAccessType("OPEN");
            store.cacheOwner(row.getRoomNo(), row.getOwnerUserId());
            store.cacheAccess(row.getRoomNo(), row.getAccessType());
            store.cacheAdmins(row.getRoomNo(), List.of("87654321"));
            var user = new RoomSessionCommand(
                    "0123456", "87654321", "login", "sid", "REGULAR", "NORMAL");
            store.join("0123456", user, "sid", "123", null);
            assertFalse(store.online("0123456", user.userId()));
            assertNull(store.currentRoomNo(user.userId(), "login"));
            // 只申请未确认时不能计入发现页，且首次查询空房不需要已有权限缓存。
            assertEquals(List.of(new RoomOnlinePreview("0123456", 0, List.of()),
                    new RoomOnlinePreview("0765432", 0, List.of())), store.previews(List.of("0123456", "0765432")));
            store.confirm("0123456", user, "sid");
            assertTrue(store.online("0123456", user.userId()));
            assertEquals("0123456", store.currentRoomNo(user.userId(), "login"));
            assertEquals(RoomRole.ADMIN, store.verify("0123456", user).roomRole());
            assertEquals("87654321", store.members("0123456", 0, 20).list().getFirst().userId());
            assertEquals(List.of("87654321"), store.previews(List.of("0123456")).getFirst().userIds());
            store.leave(user);
            assertEquals(0, store.previews(List.of("0123456")).getFirst().onlineCount());
            assertFalse(store.online("0123456", user.userId()));
            assertNull(store.currentRoomNo(user.userId(), "login"));
            assertEquals(List.of(), store.members("0123456", 0, 20).list());
            assertFalse(store.admins("0123456").list().getFirst().online());
        } finally {
            redis.shutdown();
        }
    }

    /** 原子快照必须同步校验登录、会话、角色、缓存完整性和心跳。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void readsSessionAndRejectsStaleIdentity() {
        var redis = localRedis();
        String room = "0123458";
        String uid = "87654329";
        try {
            var store = store(redis);
            var row = new RoomInfoDO();
            row.setRoomNo(room);
            row.setOwnerUserId("12345678");
            row.setAccessType("OPEN");
            store.cacheOwner(row.getRoomNo(), row.getOwnerUserId());
            store.cacheAccess(row.getRoomNo(), row.getAccessType());
            store.cacheAdmins(row.getRoomNo(), List.of(uid));
            var user = new RoomSessionCommand(room, uid, "login", "sid", "REGULAR", "NORMAL");
            store.join(room, user, "sid", "123", null);
            assertNull(store.current(room, user));
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED,
                    assertThrows(BizException.class, () -> store.verify(room, user)).errorCode());
            var confirmed = store.confirm(room, user, "sid");
            assertEquals(confirmed, store.current(room, user));
            assertEquals(confirmed, store.verify(room, user));
            var stale = new RoomSessionCommand(room, uid, "login", "old", "REGULAR", "NORMAL");
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED,
                    assertThrows(BizException.class, () -> store.verify(room, stale)).errorCode());
            var replaced = new RoomSessionCommand(room, uid, "other", "sid", "REGULAR", "NORMAL");
            assertNull(store.current(room, replaced));
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED,
                    assertThrows(BizException.class, () -> store.verify(room, replaced)).errorCode());
            // 失效准入方式不影响房主、管理员、已确认会话与名单查询。
            store.invalidateAccess(room);
            assertFalse(store.accessReady(room));
            assertTrue(store.ownerReady(room));
            assertTrue(store.adminsReady(room));
            assertEquals(RoomRole.ADMIN, store.verify(room, user).roomRole());
            assertEquals(uid, store.members(room, 0, 1).list().getFirst().userId());
            store.cacheAccess(room, "PASSWORD");
            assertEquals("PASSWORD", redis.getBucket(RoomRedisKeys.access(room)).get());
            store.invalidateAdmins(room);
            assertTrue(store.ownerReady(room));
            assertTrue(store.accessReady(room));
            assertEquals(ErrorCode.BUSY, assertThrows(BizException.class, () -> store.verify(room, user)).errorCode());
            store.cacheAdmins(room, List.of());
            assertEquals(RoomRole.MEMBER, store.verify(room, user).roomRole());
            store.cacheOwner(room, uid);
            assertEquals(RoomRole.OWNER, store.verify(room, user).roomRole());
            var members = redis.<String, String>getMap(RoomRedisKeys.members(room));
            String original = members.put(uid, "{\"sessionId\":\"old\"}");
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED,
                    assertThrows(BizException.class, () -> store.verify(room, user)).errorCode());
            members.put(uid, original);
            redis.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT).add(1, uid);
            assertNull(store.current(room, user));
            assertTrue(members.containsKey(uid));
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED,
                    assertThrows(BizException.class, () -> store.verify(room, user)).errorCode());
            store.cleanup();
            assertFalse(members.containsKey(uid));
        } finally {
            redis.shutdown();
        }
    }

    /** 跨页前置房主和管理员，普通成员不重复，离线管理员只在管理名单出现。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void pagesPriorityMembersWithOneVersion() {
        var redis = localRedis();
        String roomNo = "0311020";
        var store = store(redis);
        try {
            assertEquals(ErrorCode.BUSY, assertThrows(BizException.class,
                    () -> store.members(roomNo, 0, 2)).errorCode());
            var room = new RoomInfoDO();
            room.setRoomNo(roomNo);
            room.setOwnerUserId("55100005");
            room.setAccessType("OPEN");
            store.cacheOwner(room.getRoomNo(), room.getOwnerUserId());
            store.cacheAccess(room.getRoomNo(), room.getAccessType());
            store.cacheAdmins(room.getRoomNo(), List.of("55100002", "55100007", "55100009"));
            for (int i = 1; i <= 8; i++) {
                enter(store, roomNo, "5510000" + i);
            }
            var ids = new java.util.ArrayList<String>();
            for (int offset = 0; offset < 8; offset += 2) {
                var page = store.members(roomNo, offset, 2);
                assertEquals(8, page.total());
                assertEquals(8, page.version());
                page.list().forEach(row -> ids.add(row.userId()));
            }
            assertEquals(List.of("55100005", "55100002", "55100007", "55100001",
                    "55100003", "55100004", "55100006", "55100008"), ids);
            var admins = store.admins(roomNo);
            assertEquals(3, admins.total());
            assertEquals(2, admins.list().stream().filter(row -> row.online()).count());
            assertEquals(List.of(), store.members(roomNo, Integer.MAX_VALUE, 2).list());
            store.close(roomNo);
            assertTrue(redis.getBucket(RoomRedisKeys.closed(roomNo)).isExists());
            assertFalse(store.ownerReady(roomNo));
            assertFalse(store.accessReady(roomNo));
            assertFalse(store.adminsReady(roomNo));
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class,
                    () -> store.admins(roomNo)).errorCode());
        } finally {
            redis.shutdown();
        }
    }

    /** 轮播头像最多取九人，总人数不截断。过期、切房和解散都不能留下旧头像。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void previewsTrackConfirmedMembersAcrossRooms() {
        var redis = localRedis();
        try {
            var store = store(redis);
            var room = new RoomInfoDO();
            room.setOwnerUserId("12121212");
            room.setAccessType("OPEN");
            var rooms = List.of("0812345", "0812346");
            for (String no : rooms) {
                room.setRoomNo(no);
                store.cacheOwner(room.getRoomNo(), room.getOwnerUserId());
                store.cacheAccess(room.getRoomNo(), room.getAccessType());
                store.cacheAdmins(room.getRoomNo(), List.of());
            }
            var ids = List.of("52100001", "52100002", "52100003", "52100004", "52100005",
                    "52100006", "52100007", "52100008", "52100009", "52100010");
            for (String id : ids) {
                enter(store, rooms.getFirst(), id);
                // 第四人进房后就要能轮播，不能仍按三个可见位置截断。
                if (ids.get(3).equals(id)) {
                    assertEquals(ids.subList(0, 4), store.previews(rooms).getFirst().userIds());
                }
            }
            var first = store.previews(rooms);
            assertEquals(new RoomOnlinePreview(rooms.getFirst(), 10, ids.subList(0, 9)), first.getFirst());
            assertEquals(0, first.getLast().onlineCount());
            // 第一位切房后，原房第十位进入轮播候选。两个房间按各自房间号统计。
            enter(store, rooms.getLast(), ids.getFirst());
            assertEquals(List.of(new RoomOnlinePreview(rooms.getFirst(), 9, ids.subList(1, 10)),
                    new RoomOnlinePreview(rooms.getLast(), 1, List.of(ids.getFirst()))), store.previews(rooms));
            // 直接设置过期时间，不依赖定时调度和测试机器时钟。
            redis.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT).add(1, ids.get(1));
            assertEquals(ids.subList(2, 10), store.previews(rooms).getFirst().userIds());
            store.cleanup();
            assertEquals(8, store.previews(rooms).getFirst().onlineCount());
            ReflectionTestUtils.setField(store, "batch", 2);
            store.close(rooms.getFirst());
            store.close(rooms.getFirst());
            assertTrue(store.online(rooms.getLast(), ids.getFirst()));
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class,
                    () -> store.online(rooms.getFirst(), ids.get(2))).errorCode());
            assertEquals(new RoomOnlinePreview(rooms.getFirst(), 0, List.of()), store.previews(rooms).getFirst());
            store.close(rooms.getLast());
        } finally {
            redis.shutdown();
        }
    }

    /** 同房多人只占一个位置，游标绕回时不再返回起点，最后一人离房立即移除。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void onlineRoomsWrapOnceAndTrackLastMember() {
        var redis = localRedis();
        try {
            var store = store(redis);
            var room = new RoomInfoDO();
            room.setOwnerUserId("53100000");
            room.setAccessType("OPEN");
            var rooms = List.of("0311000", "0311001", "0311002", "0311003");
            for (String no : rooms) {
                room.setRoomNo(no);
                store.cacheOwner(room.getRoomNo(), room.getOwnerUserId());
                store.cacheAccess(room.getRoomNo(), room.getAccessType());
                store.cacheAdmins(room.getRoomNo(), List.of());
            }
            var guest = new RoomSessionCommand("0311003", "53100003", "device", "guest", "GUEST", "NORMAL");
            store.join(guest.roomNo(), guest, "guest", "53100003", null);
            assertEquals(List.of(), store.onlineRooms("", "", 10));
            store.confirm(guest.roomNo(), guest, "guest");
            enter(store, "0311000", "53100000");
            enter(store, "0311001", "53100001");
            enter(store, "0311002", "53100002");
            enter(store, "0311002", "53100004");
            // 随机顺序不固定，只检查房间集合、数量及指定起点后的读取范围。
            var first = store.onlineRooms("", "", 10);
            assertEquals(4, first.size());
            assertEquals(Set.copyOf(rooms), Set.copyOf(first.stream().map(RoomOnlinePreview::roomNo).toList()));
            assertEquals(List.of("0311003", "0311000", "0311001"), store.onlineRooms("0311002", "0311002", 10)
                    .stream().map(RoomOnlinePreview::roomNo).toList());
            assertEquals(List.of("0311001"), store.onlineRooms("0311002", "0311000", 10)
                    .stream().map(RoomOnlinePreview::roomNo).toList());

            // 切房后原房还剩一人。最后一人心跳过期时，清理前人数已为零，清理后索引也要消失。
            enter(store, "0311001", "53100004");
            store.leave(guest);
            store.close("0311000");
            redis.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT).add(1, "53100002");
            redis.<String>getScoredSortedSet(RoomRedisKeys.BASE + "0311002:deadlines").add(1, "53100002");
            var before = store.onlineRooms("0311001", "", 10);
            assertEquals(2, before.size());
            assertEquals(2, before.getFirst().onlineCount());
            assertEquals(new RoomOnlinePreview("0311002", 0, List.of()), before.getLast());
            store.cleanup();
            assertEquals(List.of(before.getFirst()), store.onlineRooms("", "", 10));
            store.close("0311001");
            assertEquals(List.of(), store.onlineRooms("", "", 10));
        } finally {
            redis.shutdown();
        }
    }

    /** 升级前已确认的会话在下一次有效心跳补齐索引，错误登录或迟到的心跳不能复活房间。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void onlyLiveRoomHeartbeatRestoresOnlineIndex() {
        var redis = localRedis();
        try {
            var store = store(redis);
            var room = new RoomInfoDO();
            room.setRoomNo("0311010");
            room.setOwnerUserId("53100010");
            room.setAccessType("OPEN");
            store.cacheOwner(room.getRoomNo(), room.getOwnerUserId());
            store.cacheAccess(room.getRoomNo(), room.getAccessType());
            store.cacheAdmins(room.getRoomNo(), List.of());
            enter(store, room.getRoomNo(), room.getOwnerUserId());
            // 模拟旧版已在房，只有全局心跳，没有在线房间索引及房内截止时间。
            var online = redis.<String>getScoredSortedSet(RoomRedisKeys.BASE + "online");
            var deadlines = redis.<String>getScoredSortedSet(RoomRedisKeys.BASE + "0311010:deadlines");
            enter(store, room.getRoomNo(), "53100011");
            online.remove(room.getRoomNo());
            deadlines.remove(room.getOwnerUserId());
            deadlines.remove("53100011");
            assertFalse(store.heartbeat("0311010", "53100010", "other"));
            // 迟到的旧房间路由不能续期新房间。
            assertFalse(store.heartbeat("0311011", "53100010", "device"));
            assertEquals(List.of(), store.onlineRooms("", "", 10));
            assertTrue(store.heartbeat("0311010", "53100010", "device"));
            assertEquals(List.of(new RoomOnlinePreview("0311010", 1, List.of("53100010"))),
                    store.onlineRooms("", "", 10));
            // 未续期的旧成员仍在普通名单中，不能出现在人数为一的在线卡片里。
            assertEquals(2, store.previews(List.of("0311010")).getFirst().onlineCount());
            var beats = redis.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT);
            assertEquals(beats.getScore("53100010"), deadlines.getScore("53100010"));
            beats.add(1, "53100010");
            deadlines.add(1, "53100010");
            assertFalse(store.heartbeat("0311010", "53100010", "device"));
            assertEquals(0, store.onlineRooms("", "", 10).getFirst().onlineCount());
            store.cleanup();
            store.close(room.getRoomNo());
            // 升级期间旧实例可能在退房时遗漏在线索引。下次查询应清除这个空房。
            online.add(0, room.getRoomNo());
            assertEquals(0, store.onlineRooms("", "", 10).getFirst().onlineCount());
            assertEquals(List.of(), store.onlineRooms("", "", 10));
        } finally {
            redis.shutdown();
        }
    }

    /** 通过正式申请与确认脚本建立即时在线会话。 */
    private static void enter(RoomMemberStore store, String roomNo, String userId) {
        String sid = roomNo + userId;
        var user = new RoomSessionCommand(roomNo, userId, "device", sid, "REGULAR", "NORMAL");
        store.join(roomNo, user, sid, userId, null);
        store.confirm(roomNo, user, sid);
    }

    /** 仅连接测试参数指定的本机临时 Redis，测试数据随临时实例销毁。 */
    private static RedissonClient localRedis() {
        var config = new RedisProperties();
        config.setHost("127.0.0.1");
        config.setPort(Integer.parseInt(System.getProperty("voice.test.redis.port")));
        return new RedisConfig().redissonClient(config);
    }

    /** 只有脚本的显式失效状态可以表示不在房，损坏的成功结果必须报错。 */
    @Test
    void separatesStateCodesFromInvalidJson() {
        var user = new RoomSessionCommand("0123456", "87654321", "login", "sid", "REGULAR", "NORMAL");
        assertEquals(ErrorCode.ROOM_SESSION_EXPIRED, assertThrows(BizException.class,
                () -> storeReturning("invalid").confirm("0123456", user, "sid")).errorCode());
        assertEquals(ErrorCode.BUSY, assertThrows(BizException.class,
                () -> storeReturning("busy").confirm("0123456", user, "sid")).errorCode());
        assertThrows(IllegalStateException.class, () -> storeReturning("null").confirm("0123456", user, "sid"));
        assertThrows(IllegalStateException.class, () -> storeReturning("{").confirm("0123456", user, "sid"));
        var offline = Mockito.mock(RedissonClient.class);
        Mockito.when(offline.createBatch()).thenThrow(new org.redisson.client.RedisException("down"));
        assertEquals(ErrorCode.ROOM_UNAVAILABLE, assertThrows(BizException.class,
                () -> store(offline).previews(List.of("0123456"))).errorCode());
        var broken = storeReturning("{\"roomRole\":\"private-value\"}");
        var error = assertThrows(IllegalStateException.class, () -> broken.confirm("0123456", user, "sid"));
        assertFalse(error.getMessage().contains("private-value"));
        assertNull(error.getCause());
    }

    /** 在 Redisson 返回处模拟脚本结果，验证真实的状态分支和 JSON 解析顺序。 */
    private RoomMemberStore storeReturning(String reply) {
        var redis = Mockito.mock(RedissonClient.class);
        var script = Mockito.mock(RScript.class, invocation -> reply);
        Mockito.when(redis.getScript()).thenReturn(script);
        return store(redis);
    }

    /** 为模拟客户端和真实 Redis 配置相同的频道和 JSON 映射。 */
    private RoomMemberStore store(RedissonClient redis) {
        var presence = Mockito.mock(UserPresenceService.class);
        Mockito.when(presence.pushChannel()).thenReturn("test-push");
        RoomMemberStore store = new RoomMemberStore();
        ReflectionTestUtils.setField(store, "presence", presence);
        ReflectionTestUtils.setField(store, "redis", redis);
        ReflectionTestUtils.setField(store, "json", json);
        return store;
    }

    /** 脚本只提供会话字段，声网凭证留给后续签发。 */
    @Test
    void sessionBeforeSigningHasNoRtcToken() {
        RoomSessionView session = JsonUtils.readRequired(json, """
                {"roomNo":"0123456","sessionId":"private-session","roomRole":"OWNER","confirmed":false,
                 "onlineCount":0,"version":12,"rtcUid":123}
                """, RoomSessionView.class);
        assertEquals("0123456", session.roomNo());
        assertEquals(RoomRole.OWNER, session.roomRole());
        assertNull(session.rtcToken());
        assertFalse(session.toString().contains("private-session"));
    }

    /** 离线管理员没有进房时间，名单仍须保留角色并保持只读。 */
    @Test
    void offlineAdminHasNoJoinTime() {
        RoomMemberListView result = JsonUtils.readRequired(json, """
                {"total":1,"version":3,"list":[{"userId":"01234567","roomRole":"ADMIN","online":false}]}
                """, RoomMemberListView.class);
        assertEquals(RoomRole.ADMIN, result.list().getFirst().roomRole());
        assertNull(result.list().getFirst().joinTime());
        assertThrows(UnsupportedOperationException.class, () -> result.list().clear());
    }
}
