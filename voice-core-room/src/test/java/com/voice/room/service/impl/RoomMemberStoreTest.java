package com.voice.room.service.impl;

import org.springframework.context.ApplicationEventPublisher;
import com.voice.room.model.RoomRevocationReady;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import com.voice.room.dataobject.RoomEventTaskDO;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dao.RoomEventTaskMapper;
import com.voice.room.dao.RoomBlacklistMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.JsonUtils;
import com.voice.infrastructure.config.RedisConfig;
import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomEventType;
import com.voice.room.enums.RoomMemberOp;
import com.voice.room.enums.RoomRole;
import com.voice.room.error.RoomKickException;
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
                () -> wrong.sessionStore.join("0123456", user, "sid", "123", null));
        assertEquals(2, error.hint().get("remainingAttempts"));
        var lock = assertThrows(com.voice.room.error.RoomPasswordException.class,
                () -> locked.sessionStore.join("0123456", user, "sid", "123", null));
        assertEquals(3599, lock.hint().get("retryAfterSeconds"));
    }

    /** 转正无需客户端提供房间号，待确认与已进房都退出，迟到的清理不能误退新登录。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void upgradeLeavesOnlyTheOriginalLogin() {
        var redis = localRedis();
        try {
            var store = store(redis);
            var sessions = store.sessionStore;
            String room = "0356123";
            String id = "53100999";
            var pending = new RoomSessionCommand(room, id, "original", "pending", "GUEST", "NORMAL");
            allow(store, pending);
            store.roleCache.cacheOwner(room, "53100998");
            store.roleCache.cacheAdmins(room, List.of());
            store.accessCache.cacheAccess(room, "OPEN");
            sessions.join(room, pending, "pending", "99101", null);
            sessions.leaveByLoginSession(id, "original");
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED, assertThrows(BizException.class,
                    () -> sessions.confirm(room, pending, "pending")).errorCode());
            var member = new RoomSessionCommand(room, id, "next", "joined", "GUEST", "NORMAL");
            sessions.join(room, member, "joined", "99102", null);
            sessions.confirm(room, member, "joined");
            sessions.leaveByLoginSession(id, "original");
            assertTrue(store.snapshots.online(room, id));
            sessions.leaveByLoginSession(id, "next");
            sessions.leaveByLoginSession(id, "next");
            assertFalse(sessions.heartbeat(room, id, "next"));
            assertNull(sessions.currentRoomNo(id, "next"));
            assertFalse(store.snapshots.online(room, id));
            assertEquals(0, store.snapshots.previews(List.of(room)).getFirst().onlineCount());
            // 两次申请分别撤权，重复退出不创建新的撤权待办。
            var tasks = redis.<String>getScoredSortedSet(RoomRedisKeys.BASE + "heartbeat:revoke").readAll();
            assertEquals(1, tasks.stream().filter(task -> task.startsWith("revoke:" + room + ":99101:")).count());
            assertEquals(1, tasks.stream().filter(task -> task.startsWith("revoke:" + room + ":99102:")).count());
        } finally {
            redis.shutdown();
        }
    }

    /** 通过真实客户端核对字符串编码、成员索引和 Lua 返回协议。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void redissonSharesRoomStateWithLua() {
        var redis = localRedis();
        try {
            Fixture store = store(redis);
            var row = new RoomInfoDO();
            row.setOwnerUserId("12345678");
            row.setRoomNo("0123456");
            row.setAccessType("OPEN");
            store.roleCache.cacheOwner(row.getRoomNo(), row.getOwnerUserId());
            store.accessCache.cacheAccess(row.getRoomNo(), row.getAccessType());
            store.roleCache.cacheAdmins(row.getRoomNo(), List.of("87654321"));
            var user = new RoomSessionCommand(
                    "0123456", "87654321", "login", "sid", "REGULAR", "NORMAL");
            allow(store, user);
            store.sessionStore.join("0123456", user, "sid", "123", null);
            assertFalse(store.snapshots.online("0123456", user.userId()));
            assertNull(store.sessionStore.currentRoomNo(user.userId(), "login"));
            assertNull(store.snapshots.currentRoomNo(user.userId()));
            // 只申请未确认时不能计入发现页，且首次查询空房不需要已有权限缓存。
            assertEquals(List.of(new RoomOnlinePreview("0123456", 0, List.of()),
                    new RoomOnlinePreview("0765432", 0, List.of())), store.snapshots.previews(List.of("0123456", "0765432")));
            store.sessionStore.confirm("0123456", user, "sid");
            assertTrue(store.snapshots.online("0123456", user.userId()));
            assertEquals("0123456", store.sessionStore.currentRoomNo(user.userId(), "login"));
            assertEquals("0123456", store.snapshots.currentRoomNo(user.userId()));
            assertEquals(RoomRole.ADMIN, store.sessionStore.verify("0123456", user).roomRole());
            assertEquals("87654321", store.roster.members("0123456", 0, 20).list().getFirst().userId());
            assertEquals(List.of("87654321"), store.snapshots.previews(List.of("0123456")).getFirst().userIds());
            store.sessionStore.leave(user);
            assertEquals(0, store.snapshots.previews(List.of("0123456")).getFirst().onlineCount());
            assertFalse(store.snapshots.online("0123456", user.userId()));
            assertNull(store.sessionStore.currentRoomNo(user.userId(), "login"));
            assertNull(store.snapshots.currentRoomNo(user.userId()));
            assertEquals(List.of(), store.roster.members("0123456", 0, 20).list());
            assertFalse(store.roster.admins("0123456").list().getFirst().online());
        } finally {
            redis.shutdown();
        }
    }

    /** 核对 Lua 的成员、解散事件及 Java 传入的两种角色事件，角色广播不能推进名单版本。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void broadcastsRoomEventTypesInOrder() throws Exception {
        var redis = localRedis();
        try {
            var members = store(redis);
            String room = "0219938";
            String user = "88880018";
            members.roleCache.cacheOwner(room, "10000000");
            members.accessCache.cacheAccess(room, "OPEN");
            members.roleCache.cacheAdmins(room, List.of(user));
            var frames = new java.util.concurrent.LinkedBlockingQueue<String>();
            redis.getTopic(RoomRedisKeys.channel(members.presence.pushChannel())).addListener(String.class,
                    (channel, body) -> frames.add(body));
            enter(members, room, user);
            var version = redis.getAtomicLong(RoomRedisKeys.BASE + room + ":memberVersion");
            long before = version.get();
            members.delivery.publishRole(room, user, RoomRole.ADMIN);
            members.roleCache.cacheAdmins(room, List.of());
            members.delivery.publishRole(room, user, RoomRole.MEMBER);
            assertEquals(before, version.get());
            members.sessionStore.leave(new RoomSessionCommand(room, user, "device", room + user, "REGULAR", "NORMAL"));
            members.cleanupStore.close(room);
            for (RoomEventType expected : List.of(RoomEventType.ROOM_MEMBER_JOINED, RoomEventType.ROOM_ADMIN_ADDED,
                    RoomEventType.ROOM_ADMIN_REMOVED, RoomEventType.ROOM_MEMBER_LEFT, RoomEventType.ROOM_DISSOLVED)) {
                String body = frames.poll(3, java.util.concurrent.TimeUnit.SECONDS);
                org.junit.jupiter.api.Assertions.assertNotNull(body, expected.name());
                assertEquals(expected.name(), json.readTree(body).path("eventType").asText());
            }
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
            store.roleCache.cacheOwner(row.getRoomNo(), row.getOwnerUserId());
            store.accessCache.cacheAccess(row.getRoomNo(), row.getAccessType());
            store.roleCache.cacheAdmins(row.getRoomNo(), List.of(uid));
            var user = new RoomSessionCommand(room, uid, "login", "sid", "REGULAR", "NORMAL");
            allow(store, user);
            store.sessionStore.join(room, user, "sid", "123", null);
            assertNull(store.sessionStore.current(room, user));
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED,
                    assertThrows(BizException.class, () -> store.sessionStore.verify(room, user)).errorCode());
            var confirmed = store.sessionStore.confirm(room, user, "sid");
            assertEquals(confirmed, store.sessionStore.current(room, user));
            assertEquals(confirmed, store.sessionStore.verify(room, user));
            var stale = new RoomSessionCommand(room, uid, "login", "old", "REGULAR", "NORMAL");
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED,
                    assertThrows(BizException.class, () -> store.sessionStore.verify(room, stale)).errorCode());
            var replaced = new RoomSessionCommand(room, uid, "other", "sid", "REGULAR", "NORMAL");
            assertNull(store.sessionStore.current(room, replaced));
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED,
                    assertThrows(BizException.class, () -> store.sessionStore.verify(room, replaced)).errorCode());
            // 失效准入方式不影响房主、管理员、已确认会话与名单查询。
            store.accessCache.invalidateAccess(room);
            assertFalse(store.accessCache.accessReady(room));
            assertTrue(store.roleCache.ownerReady(room));
            assertTrue(store.roleCache.adminsReady(room));
            assertEquals(RoomRole.ADMIN, store.sessionStore.verify(room, user).roomRole());
            assertEquals(uid, store.roster.members(room, 0, 1).list().getFirst().userId());
            store.accessCache.cacheAccess(room, "PASSWORD");
            assertEquals("PASSWORD", redis.getBucket(RoomRedisKeys.access(room)).get());
            store.roleCache.invalidateAdmins(room);
            assertTrue(store.roleCache.ownerReady(room));
            assertTrue(store.accessCache.accessReady(room));
            assertEquals(ErrorCode.BUSY, assertThrows(BizException.class, () -> store.sessionStore.verify(room, user)).errorCode());
            store.roleCache.cacheAdmins(room, List.of());
            assertEquals(RoomRole.MEMBER, store.sessionStore.verify(room, user).roomRole());
            store.roleCache.cacheOwner(room, uid);
            assertEquals(RoomRole.OWNER, store.sessionStore.verify(room, user).roomRole());
            var members = redis.<String, String>getMap(RoomRedisKeys.members(room));
            String original = members.put(uid, "{\"sessionId\":\"old\"}");
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED,
                    assertThrows(BizException.class, () -> store.sessionStore.verify(room, user)).errorCode());
            members.put(uid, original);
            redis.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT).add(1, uid);
            assertNull(store.sessionStore.current(room, user));
            assertTrue(members.containsKey(uid));
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED,
                    assertThrows(BizException.class, () -> store.sessionStore.verify(room, user)).errorCode());
            store.cleanupStore.cleanup();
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
                    () -> store.roster.members(roomNo, 0, 2)).errorCode());
            var room = new RoomInfoDO();
            room.setRoomNo(roomNo);
            room.setOwnerUserId("55100005");
            room.setAccessType("OPEN");
            store.roleCache.cacheOwner(room.getRoomNo(), room.getOwnerUserId());
            store.accessCache.cacheAccess(room.getRoomNo(), room.getAccessType());
            store.roleCache.cacheAdmins(room.getRoomNo(), List.of("55100002", "55100007", "55100009"));
            for (int i = 1; i <= 8; i++) {
                enter(store, roomNo, "5510000" + i);
            }
            var ids = new java.util.ArrayList<String>();
            for (int offset = 0; offset < 8; offset += 2) {
                var page = store.roster.members(roomNo, offset, 2);
                assertEquals(8, page.total());
                assertEquals(8, page.version());
                page.list().forEach(row -> ids.add(row.userId()));
            }
            assertEquals(List.of("55100005", "55100002", "55100007", "55100001",
                    "55100003", "55100004", "55100006", "55100008"), ids);
            var admins = store.roster.admins(roomNo);
            assertEquals(3, admins.total());
            assertEquals(2, admins.list().stream().filter(row -> row.online()).count());
            assertEquals(List.of(), store.roster.members(roomNo, Integer.MAX_VALUE, 2).list());
            // 事务提交时必须立即停止准入，成员索引交给异步阶段继续回收。
            store.cleanupStore.beginClose(roomNo);
            assertTrue(redis.getBucket(RoomRedisKeys.closed(roomNo)).isExists());
            assertFalse(redis.getMap(RoomRedisKeys.members(roomNo)).isExists());
            store.cleanupStore.close(roomNo);
            assertTrue(redis.getBucket(RoomRedisKeys.closed(roomNo)).isExists());
            assertFalse(store.roleCache.ownerReady(roomNo));
            assertFalse(store.accessCache.accessReady(roomNo));
            assertFalse(store.roleCache.adminsReady(roomNo));
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class,
                    () -> store.roster.admins(roomNo)).errorCode());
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
                store.roleCache.cacheOwner(room.getRoomNo(), room.getOwnerUserId());
                store.accessCache.cacheAccess(room.getRoomNo(), room.getAccessType());
                store.roleCache.cacheAdmins(room.getRoomNo(), List.of());
            }
            var ids = List.of("52100001", "52100002", "52100003", "52100004", "52100005",
                    "52100006", "52100007", "52100008", "52100009", "52100010");
            for (String id : ids) {
                enter(store, rooms.getFirst(), id);
                // 第四人进房后就要能轮播，不能仍按三个可见位置截断。
                if (ids.get(3).equals(id)) {
                    assertEquals(ids.subList(0, 4), store.snapshots.previews(rooms).getFirst().userIds());
                }
            }
            var first = store.snapshots.previews(rooms);
            assertEquals(new RoomOnlinePreview(rooms.getFirst(), 10, ids.subList(0, 9)), first.getFirst());
            assertEquals(0, first.getLast().onlineCount());
            // 第一位切房后，原房第十位进入轮播候选。两个房间按各自房间号统计。
            enter(store, rooms.getLast(), ids.getFirst());
            assertEquals(List.of(new RoomOnlinePreview(rooms.getFirst(), 9, ids.subList(1, 10)),
                    new RoomOnlinePreview(rooms.getLast(), 1, List.of(ids.getFirst()))), store.snapshots.previews(rooms));
            // 直接设置过期时间，不依赖定时调度和测试机器时钟。
            redis.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT).add(1, ids.get(1));
            assertEquals(ids.subList(2, 10), store.snapshots.previews(rooms).getFirst().userIds());
            store.cleanupStore.cleanup();
            assertEquals(8, store.snapshots.previews(rooms).getFirst().onlineCount());
            ReflectionTestUtils.setField(store.cleanupStore, "batch", 2);
            store.cleanupStore.close(rooms.getFirst());
            store.cleanupStore.close(rooms.getFirst());
            assertTrue(store.snapshots.online(rooms.getLast(), ids.getFirst()));
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class,
                    () -> store.snapshots.online(rooms.getFirst(), ids.get(2))).errorCode());
            assertEquals(new RoomOnlinePreview(rooms.getFirst(), 0, List.of()), store.snapshots.previews(rooms).getFirst());
            store.cleanupStore.close(rooms.getLast());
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
                store.roleCache.cacheOwner(room.getRoomNo(), room.getOwnerUserId());
                store.accessCache.cacheAccess(room.getRoomNo(), room.getAccessType());
                store.roleCache.cacheAdmins(room.getRoomNo(), List.of());
            }
            var guest = new RoomSessionCommand("0311003", "53100003", "device", "guest", "GUEST", "NORMAL");
            allow(store, guest);
            store.sessionStore.join(guest.roomNo(), guest, "guest", "53100003", null);
            assertEquals(List.of(), store.onlineIndex.onlineRooms("", "", 10));
            store.sessionStore.confirm(guest.roomNo(), guest, "guest");
            enter(store, "0311000", "53100000");
            enter(store, "0311001", "53100001");
            enter(store, "0311002", "53100002");
            enter(store, "0311002", "53100004");
            // 随机顺序不固定，只检查房间集合、数量及指定起点后的读取范围。
            var first = store.onlineIndex.onlineRooms("", "", 10);
            assertEquals(4, first.size());
            assertEquals(Set.copyOf(rooms), Set.copyOf(first.stream().map(RoomOnlinePreview::roomNo).toList()));
            assertEquals(List.of("0311003", "0311000", "0311001"), store.onlineIndex.onlineRooms("0311002", "0311002", 10)
                    .stream().map(RoomOnlinePreview::roomNo).toList());
            assertEquals(List.of("0311001"), store.onlineIndex.onlineRooms("0311002", "0311000", 10)
                    .stream().map(RoomOnlinePreview::roomNo).toList());

            // 切房后原房还剩一人。最后一人心跳过期时，清理前人数已为零，清理后索引也要消失。
            enter(store, "0311001", "53100004");
            store.sessionStore.leave(guest);
            store.cleanupStore.close("0311000");
            redis.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT).add(1, "53100002");
            redis.<String>getScoredSortedSet(RoomRedisKeys.BASE + "0311002:deadlines").add(1, "53100002");
            var before = store.onlineIndex.onlineRooms("0311001", "", 10);
            assertEquals(2, before.size());
            assertEquals(2, before.getFirst().onlineCount());
            assertEquals(new RoomOnlinePreview("0311002", 0, List.of()), before.getLast());
            store.cleanupStore.cleanup();
            assertEquals(List.of(before.getFirst()), store.onlineIndex.onlineRooms("", "", 10));
            store.cleanupStore.close("0311001");
            assertEquals(List.of(), store.onlineIndex.onlineRooms("", "", 10));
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
            store.roleCache.cacheOwner(room.getRoomNo(), room.getOwnerUserId());
            store.accessCache.cacheAccess(room.getRoomNo(), room.getAccessType());
            store.roleCache.cacheAdmins(room.getRoomNo(), List.of());
            enter(store, room.getRoomNo(), room.getOwnerUserId());
            // 模拟旧版已在房，只有全局心跳，没有在线房间索引及房内截止时间。
            var online = redis.<String>getScoredSortedSet(RoomRedisKeys.BASE + "online");
            var deadlines = redis.<String>getScoredSortedSet(RoomRedisKeys.BASE + "0311010:deadlines");
            enter(store, room.getRoomNo(), "53100011");
            online.remove(room.getRoomNo());
            deadlines.remove(room.getOwnerUserId());
            deadlines.remove("53100011");
            assertFalse(store.sessionStore.heartbeat("0311010", "53100010", "other"));
            // 迟到的旧房间路由不能续期新房间。
            assertFalse(store.sessionStore.heartbeat("0311011", "53100010", "device"));
            assertEquals(List.of(), store.onlineIndex.onlineRooms("", "", 10));
            assertTrue(store.sessionStore.heartbeat("0311010", "53100010", "device"));
            assertEquals(List.of(new RoomOnlinePreview("0311010", 1, List.of("53100010"))),
                    store.onlineIndex.onlineRooms("", "", 10));
            // 未续期的旧成员仍在普通名单中，不能出现在人数为一的在线卡片里。
            assertEquals(2, store.snapshots.previews(List.of("0311010")).getFirst().onlineCount());
            var beats = redis.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT);
            assertEquals(beats.getScore("53100010"), deadlines.getScore("53100010"));
            beats.add(1, "53100010");
            deadlines.add(1, "53100010");
            assertFalse(store.sessionStore.heartbeat("0311010", "53100010", "device"));
            assertEquals(0, store.onlineIndex.onlineRooms("", "", 10).getFirst().onlineCount());
            store.cleanupStore.cleanup();
            store.cleanupStore.close(room.getRoomNo());
            // 升级期间旧实例可能在退房时遗漏在线索引。下次查询应清除这个空房。
            online.add(0, room.getRoomNo());
            assertEquals(0, store.onlineIndex.onlineRooms("", "", 10).getFirst().onlineCount());
            assertEquals(List.of(), store.onlineIndex.onlineRooms("", "", 10));
        } finally {
            redis.shutdown();
        }
    }

    /** Track 查询期间切房需复核新房间，过期、关闭的会话不返回也不续期。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void trackRechecksRoomSwitchAndIgnoresExpiredOrClosedSession() {
        var redis = localRedis();
        try {
            var store = store(redis);
            String room = "0318732";
            String next = "0318733";
            String user = "90589934";
            for (String id : List.of(room, next)) {
                store.roleCache.cacheOwner(id, "10000000");
                store.accessCache.cacheAccess(id, "OPEN");
                store.roleCache.cacheAdmins(id, List.of());
            }
            enter(store, room, user);
            // 首次读到旧房间号后切换到新房间，两个房间均走真实的进房确认。
            var snapshots = Mockito.spy(store.snapshots);
            Mockito.doAnswer(invocation -> {
                enter(store, next, user);
                return invocation.callRealMethod();
            }).when(snapshots).online(room, user);
            assertEquals(next, snapshots.currentRoomNo(user));

            var beats = redis.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT);
            beats.add(1, user);
            assertNull(store.snapshots.currentRoomNo(user));
            assertEquals(1D, beats.getScore(user));
            beats.add(store.snapshots.now() + 90000, user);
            store.cleanupStore.beginClose(next);
            assertNull(store.snapshots.currentRoomNo(user));
            assertEquals(ErrorCode.NOT_FOUND,
                    assertThrows(BizException.class, () -> store.snapshots.online(next, user)).errorCode());
            store.cleanupStore.close(next);
        } finally {
            redis.shutdown();
        }
    }

    /** 通过正式申请与确认脚本建立即时在线会话。 */
    private static void enter(Fixture store, String roomNo, String userId) {
        String sid = roomNo + userId;
        var user = new RoomSessionCommand(roomNo, userId, "device", sid, "REGULAR", "NORMAL");
        allow(store, user);
        store.sessionStore.join(roomNo, user, sid, userId, null);
        store.sessionStore.confirm(roomNo, user, sid);
    }

    /** 黑名单只缓存一份。缓存重建时即使已有旧会话也不能继续续期。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void blacklistRefillsOnceAndRejectsHeartbeat() throws Exception {
        RedissonClient redis = localRedis();
        try {
            var room = new RoomInfoDO();
            room.setStatus("ACTIVE");
            String number = "0315201";
            String user = "88888001";
            var rooms = Mockito.mock(RoomInfoMapper.class);
            Mockito.when(rooms.lock(number)).thenReturn(room);
            var blocks = Mockito.mock(RoomBlacklistMapper.class);
            Mockito.when(blocks.users(number)).thenReturn(List.of(user));
            var tx = Mockito.mock(TransactionTemplate.class);
            Mockito.doCallRealMethod().when(tx).executeWithoutResult(Mockito.any());
            Mockito.when(tx.execute(Mockito.any())).thenAnswer(call ->
                    ((TransactionCallback<?>) call.getArgument(0)).doInTransaction(null));
            var cache = new RoomBlacklistStore();
            var personal = Mockito.mock(com.voice.user.dao.UserBlacklistMapper.class);
            room.setOwnerUserId("10000000");
            Mockito.when(personal.targets("10000000")).thenReturn(List.of("88888003"));
            ReflectionTestUtils.setField(cache, "personal", personal);
            ReflectionTestUtils.setField(cache, "redis", redis);
            ReflectionTestUtils.setField(cache, "blocks", blocks);
            ReflectionTestUtils.setField(cache, "rooms", rooms);
            ReflectionTestUtils.setField(cache, "transactions", tx);
            var members = store(redis);
            ReflectionTestUtils.setField(members.sessionStore, "blacklist", cache);
            members.roleCache.cacheOwner(number, "10000000");
            members.accessCache.cacheAccess(number, "OPEN");
            members.roleCache.cacheAdmins(number, List.of());
            enter(members, number, user);
            cache.invalidate(number);
            // 同一轮回填只借一次连接，不同用户必须分别判断是否在黑名单内。
            try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var start = new java.util.concurrent.CountDownLatch(1);
                var results = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
                for (int index = 0; index < 100; index++) {
                    String account = index % 2 == 0 ? user : "88888002";
                    results.add(workers.submit(() -> {
                        start.await();
                        return cache.blocked(number, account);
                    }));
                }
                start.countDown();
                for (int index = 0; index < results.size(); index++) {
                    assertEquals(index % 2 == 0, results.get(index).get(5, java.util.concurrent.TimeUnit.SECONDS));
                }
            }
            Mockito.verify(rooms).lock(number);
            assertFalse(members.sessionStore.heartbeat(number, user, "device"));
            assertEquals(ErrorCode.ROOM_BLACKLISTED, assertThrows(BizException.class,
                    () -> cache.requireAllowed(number, user)).errorCode());
            var old = new RoomSessionCommand(number, user, "device", number + user, "REGULAR", "NORMAL");
            assertEquals(ErrorCode.ROOM_BLACKLISTED, assertThrows(BizException.class,
                    () -> members.sessionStore.verify(number, old)).errorCode());
            cache.requireAllowed(number, "88888002");
            Mockito.verify(blocks).users(number);
            assertEquals(3, redis.getSet(RoomRedisKeys.blacklist(number)).size());
            assertEquals(ErrorCode.ROOM_PERMISSION_DENIED, assertThrows(BizException.class,
                    () -> cache.requireAllowed(number, "88888003")).errorCode());
            assertTrue(redis.getSet(RoomRedisKeys.blacklist(number)).contains(RoomRedisKeys.ownerBlock("88888003")));
            var denied = new RoomSessionCommand(number, "88888003", "device", null, "GUEST", "NORMAL");
            assertEquals(ErrorCode.ROOM_PERMISSION_DENIED, assertThrows(BizException.class,
                    () -> members.sessionStore.join(number, denied, "new", "123", null)).errorCode());
            // 已在房的成员在数据库提交后还未执行移除时，心跳和会话读取也不能放行。
            redis.getSet(RoomRedisKeys.blacklist(number)).add(RoomRedisKeys.ownerBlock(user));
            redis.getSet(RoomRedisKeys.blacklist(number)).remove(user);
            assertFalse(members.sessionStore.heartbeat(number, user, "device"));
            assertEquals(ErrorCode.ROOM_PERMISSION_DENIED, assertThrows(BizException.class,
                    () -> members.sessionStore.verify(number, old)).errorCode());
            members.cleanupStore.close(number);
        } finally {
            redis.shutdown();
        }
    }

    /** 用真实频道和撤权队列验证踢出时的私信、广播和会话隔离。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void concurrentKickRemovesGuestOnce() throws Exception {
        var redis = localRedis();
        var members = store(redis);
        String room = "0327101";
        String uid = "88888101";
        String scope = RoomRedisKeys.BASE + room + ":kick:" + uid;
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var actor = prepareKick(members, room);
            var guest = new RoomSessionCommand(room, uid, "mobile", "guest-sid", "GUEST", "INCOMPLETE");
            members.sessionStore.join(room, guest, guest.sessionId(), "68101", null);
            members.sessionStore.confirm(room, guest, guest.sessionId());
            var events = Mockito.mock(ApplicationEventPublisher.class);
            var removal = removalService(members, events);
            var direct = new java.util.concurrent.LinkedBlockingQueue<String>();
            var broadcast = new java.util.concurrent.LinkedBlockingQueue<String>();
            String push = members.presence.pushChannel();
            redis.getTopic(push).addListener(String.class, (channel, message) -> direct.add(message));
            redis.getTopic(RoomRedisKeys.channel(push)).addListener(String.class, (channel, message) -> broadcast.add(message));
            // 两个请求都已拿到相同的目标快照，只有一个可以产生计数和撤权。
            var barrier = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.Callable<Boolean> kick = () -> {
                barrier.await(5, java.util.concurrent.TimeUnit.SECONDS);
                try {
                    removal.kick(actor, uid, guest.sessionId());
                    return true;
                } catch (BizException ex) {
                    assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, ex.errorCode());
                    return false;
                }
            };
            var first = workers.submit(kick);
            var second = workers.submit(kick);
            org.junit.jupiter.api.Assertions.assertNotEquals(first.get(), second.get());
            assertEquals("1", redis.getBucket(scope + ":count").get());
            String message = direct.poll(3, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue(message.startsWith(uid + "|"));
            var frame = json.readTree(message.substring(uid.length() + 1));
            assertEquals("ROOM_KICKED", frame.path("eventType").asText());
            assertEquals(RoomEventType.ROOM_KICKED.name(), frame.path("eventType").asText());
            assertEquals(room, frame.path("roomNo").asText());
            assertFalse(frame.has("version"));
            var data = frame.path("data");
            assertEquals(2, data.size());
            assertEquals("guest-sid", data.path("sessionId").asText());
            int seconds = data.path("retryAfterSeconds").asInt();
            assertTrue(seconds > 0 && seconds <= 180);
            assertEquals(seconds, redis.getBucket(scope + ":lock").remainTimeToLive() / 1000.0, 2);
            var left = json.readTree(broadcast.poll(3, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(RoomEventType.ROOM_MEMBER_LEFT.name(), left.path("eventType").asText());
            assertEquals(json.readTree("{\"userId\":\"88888101\",\"onlineCount\":1}"), left.path("data"));
            var event = org.mockito.ArgumentCaptor.forClass(RoomRevocationReady.class);
            Mockito.verify(events).publishEvent(event.capture());
            String task = event.getValue().task();
            assertTrue(task.startsWith("revoke:" + room + ":68101:"));
            assertTrue(redis.getScoredSortedSet(RoomRedisKeys.BASE + "heartbeat:revoke").contains(task));
            assertFalse(members.sessionStore.heartbeat(room, uid, "mobile"));
            assertNull(members.sessionStore.currentRoomNo(uid, "mobile"));
            assertFalse(members.snapshots.online(room, uid));
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED, assertThrows(BizException.class,
                    () -> members.sessionStore.verify(room, guest)).errorCode());
            assertNull(redis.getScoredSortedSet(RoomRedisKeys.BASE + room + ":deadlines").getScore(uid));
        } finally {
            closeKickRooms(members, scope, room);
        }
    }

    /** 逐档核对同房次数、自然日截止时间和管理员免密情况下的准入拒绝。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void kickCooldownUsesBusinessMidnightAndSurvivesNewLogin() {
        var redis = localRedis();
        var members = store(redis);
        String room = "0327102";
        String uid = "88888102";
        String scope = RoomRedisKeys.BASE + room + ":kick:" + uid;
        try {
            var actor = prepareKick(members, room);
            var removal = removalService(members, Mockito.mock(ApplicationEventPublisher.class));
            members.roleCache.cacheAdmins(room, List.of(uid));
            members.accessCache.cacheAccess(room, "PASSWORD");
            var count = redis.getBucket(scope + ":count");
            var lock = redis.getBucket(scope + ":lock");
            for (int n = 1; n <= 4; n++) {
                var user = new RoomSessionCommand(room, uid, "login-" + n, "sid-" + n, "REGULAR", "NORMAL");
                members.sessionStore.join(room, user, user.sessionId(), "6830" + n, null);
                assertEquals(RoomRole.ADMIN, members.sessionStore.confirm(room, user, user.sessionId()).roomRole());
                removal.kick(actor, uid, user.sessionId());
                assertEquals(Integer.toString(n), count.get());
                long now = members.snapshots.now();
                var local = java.time.Instant.ofEpochMilli(now).atOffset(java.time.ZoneOffset.ofHours(3));
                long midnight = local.toLocalDate().plusDays(1).atStartOfDay().toInstant(local.getOffset()).toEpochMilli();
                assertEquals(midnight - now, count.remainTimeToLive(), 1500);
                long duration = Math.min(midnight - now, switch (n) {
                    case 1 -> 180000;
                    case 2 -> 1800000;
                    case 3 -> 10800000;
                    default -> midnight - now;
                });
                assertEquals(duration, lock.remainTimeToLive(), 1500);
                var retry = new RoomSessionCommand(room, uid, "other-device", null, "REGULAR", "NORMAL");
                var ex = assertThrows(RoomKickException.class,
                        () -> members.sessionStore.join(room, retry, "retry", "69102", null));
                assertEquals(ErrorCode.ROOM_KICKED, ex.errorCode());
                assertEquals(duration / 1000.0, ex.hint().get("retryAfterSeconds"), 2);
                assertThrows(RoomKickException.class, () -> members.sessionStore.confirm(room, user, user.sessionId()));
                // 模拟冷却到期再入房，保留计数，不能在重新进房时清零。
                lock.delete();
            }
        } finally {
            closeKickRooms(members, scope, room);
        }
    }

    /** UTC+3 当日只剩一分钟时，各档冷却、单播和重新进房提示都以零点为上限。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void kickAtEndOfDayCapsEveryTierAndNotice() throws Exception {
        var redis = localRedis();
        var members = store(redis);
        String room = "0327105";
        String uid = "88888105";
        String scope = RoomRedisKeys.BASE + room + ":kick:" + uid;
        try {
            var actor = prepareKick(members, room);
            String direct = members.presence.pushChannel();
            var notices = new java.util.concurrent.LinkedBlockingQueue<String>();
            redis.getTopic(direct).addListener(String.class, (channel, message) -> notices.add(message));
            // 只替换测试脚本中的 Redis 时钟，保留实际计数、过期和通知逻辑。
            long late = java.time.OffsetDateTime.parse("2025-12-31T23:59:00+03:00").toEpochSecond();
            var op = RoomMemberOp.KICK;
            String script = op.script().replace("call('TIME')", "{" + late + ",0}");
            for (int n = 1; n <= 4; n++) {
                enter(members, room, uid);
                RoomScripts.execute(redis, op.code(), script, RoomRedisKeys.channel(direct), room,
                        actor.userId(), actor.loginSessionId(), actor.sessionId(), uid, room + uid, direct,
                        RoomEventType.ROOM_KICKED.name());
                assertEquals(Integer.toString(n), redis.getBucket(scope + ":count").get());
                assertEquals(60000, redis.getBucket(scope + ":count").remainTimeToLive(), 1500);
                assertEquals(60000, redis.getBucket(scope + ":lock").remainTimeToLive(), 1500);
                String notice = notices.poll(3, java.util.concurrent.TimeUnit.SECONDS);
                assertEquals(60, json.readTree(notice.substring(uid.length() + 1)).at("/data/retryAfterSeconds").asInt());
                var denied = assertThrows(RoomKickException.class, () -> enter(members, room, uid));
                assertEquals(60, denied.hint().get("retryAfterSeconds"), 2);
                // 仅模拟本档解禁，保留当日次数以覆盖下一档。
                redis.getBucket(scope + ":lock").delete();
            }
        } finally {
            closeKickRooms(members, scope, room);
        }
    }

    /** 迟到操作不能踢掉新会话，冷却期间尝试切回原房不得丢失当前房间或消耗密码次数。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void staleKickAndBlockedSwitchKeepCurrentRoom() {
        var redis = localRedis();
        var members = store(redis);
        String room = "0327103";
        String other = "0327104";
        String uid = "88888103";
        String scope = RoomRedisKeys.BASE + room + ":kick:" + uid;
        try {
            var actor = prepareKick(members, room);
            var events = Mockito.mock(ApplicationEventPublisher.class);
            var removal = removalService(members, events);
            var user = new RoomSessionCommand(room, uid, "device", "new", "REGULAR", "NORMAL");
            members.sessionStore.join(room, user, "new", "68103", null);
            assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, assertThrows(BizException.class,
                    () -> removal.kick(actor, uid, "new")).errorCode());
            members.sessionStore.confirm(room, user, "new");
            var stale = new RoomSessionCommand(room, actor.userId(), "device", "old", "REGULAR", "NORMAL");
            assertEquals(ErrorCode.ROOM_SESSION_EXPIRED, assertThrows(BizException.class,
                    () -> removal.kick(stale, uid, "new")).errorCode());
            assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, assertThrows(BizException.class,
                    () -> removal.kick(actor, uid, "old")).errorCode());
            assertEquals("new", members.snapshots.onlineSession(room, uid));
            // 心跳在准备写入时已失效，即使名单尚未清理，也不能累计一次踢出。
            var beats = redis.<String>getScoredSortedSet(RoomRedisKeys.HEARTBEAT);
            double deadline = beats.getScore(uid);
            beats.add(1, uid);
            assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, assertThrows(BizException.class,
                    () -> removal.kick(actor, uid, "new")).errorCode());
            beats.add(deadline, uid);
            assertFalse(redis.getBucket(scope + ":count").isExists());
            Mockito.verifyNoInteractions(events);
            removal.kick(actor, uid, "new");
            members.roleCache.cacheOwner(other, "10000001");
            members.roleCache.cacheAdmins(other, List.of());
            members.accessCache.cacheAccess(other, "OPEN");
            enter(members, other, uid);
            members.accessCache.cacheAccess(room, "PASSWORD");
            // 重试按剩余时间提示，不能重新开始三分钟倒计时。
            redis.getBucket(scope + ":lock").expire(java.time.Duration.ofSeconds(42));
            var blocked = assertThrows(RoomKickException.class,
                    () -> members.sessionStore.join(room, user, "retry", "69103", null, "fail"));
            assertEquals(42, blocked.hint().get("retryAfterSeconds"), 1);
            assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, assertThrows(BizException.class,
                    () -> removal.kick(actor, uid, "new")).errorCode());
            assertEquals(other + uid, members.snapshots.onlineSession(other, uid));
            assertEquals("1", redis.getBucket(scope + ":count").get());
            assertFalse(redis.getBucket(RoomRedisKeys.BASE + room + ":password:" + uid + ":fail").isExists());
        } finally {
            closeKickRooms(members, scope, room, other);
        }
    }

    /** 释放本用例留下的房主及切房用户，避免影响共享在线房间索引。 */
    private static void closeKickRooms(Fixture members, String scope, String... rooms) {
        try {
            for (String room : rooms) {
                members.cleanupStore.close(room);
                members.redis.getKeys().delete(RoomRedisKeys.closed(room));
            }
            members.redis.getKeys().delete(scope + ":count", scope + ":lock");
        } finally {
            members.redis.shutdown();
        }
    }

    /** 建立已确认的房主会话，后续踢出脚本使用同一登录和会话快照。 */
    private static RoomSessionCommand prepareKick(Fixture members, String room) {
        String owner = "881" + room.substring(2);
        members.roleCache.cacheOwner(room, owner);
        members.roleCache.cacheAdmins(room, List.of());
        members.accessCache.cacheAccess(room, "OPEN");
        enter(members, room, owner);
        return new RoomSessionCommand(room, owner, "device", room + owner, "REGULAR", "NORMAL");
    }

    /** 强制退房使用真实房间 Redis 和个人频道，撤权由测试捕获。 */
    private static RoomRemovalService removalService(Fixture members, ApplicationEventPublisher events) {
        var removal = new RoomRemovalService();
        ReflectionTestUtils.setField(removal, "redis", members.redis);
        ReflectionTestUtils.setField(removal, "presence", members.presence);
        ReflectionTestUtils.setField(removal, "events", events);
        return removal;
    }

    /** 清理补偿只认原会话。即时撤权携带的任务键必须已经写入 Redis。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void removalRetryNeverKicksNewSession() throws Exception {
        var redis = localRedis();
        try {
            var members = store(redis);
            String number = "0315202";
            String user = "88888003";
            members.roleCache.cacheOwner(number, "10000000");
            members.accessCache.cacheAccess(number, "OPEN");
            members.roleCache.cacheAdmins(number, List.of());
            enter(members, number, user);
            var tasks = Mockito.mock(RoomEventTaskMapper.class);
            var events = Mockito.mock(ApplicationEventPublisher.class);
            var removal = removalService(members, events);
            ReflectionTestUtils.setField(removal, "tasks", tasks);
            ReflectionTestUtils.setField(removal, "worker", new org.springframework.core.task.SyncTaskExecutor());
            Mockito.doAnswer(call -> {
                call.getArgument(0, RoomEventTaskDO.class).setId(41L);
                return null;
            }).when(tasks).insert(Mockito.any());
            var direct = new java.util.concurrent.CompletableFuture<String>();
            redis.getTopic(members.presence.pushChannel()).addListener(String.class, (channel, body) -> direct.complete(body));
            removal.enqueue(number, user, members.snapshots.onlineSession(number, user), RoomEventType.ROOM_BLACKLISTED);
            String frame = direct.get(3, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue(frame.startsWith(user + "|"));
            var payload = json.readTree(frame.substring(user.length() + 1));
            assertEquals("ROOM_BLACKLISTED", payload.path("eventType").asText());
            assertEquals(number + user, payload.path("data").path("sessionId").asText());
            var task = org.mockito.ArgumentCaptor.forClass(RoomEventTaskDO.class);
            Mockito.verify(tasks).insert(task.capture());
            assertEquals(RoomEventType.ROOM_BLACKLISTED.name(), task.getValue().getEventType());
            Mockito.verify(tasks).complete(41L, RoomEventType.ROOM_BLACKLISTED);
            var event = org.mockito.ArgumentCaptor.forClass(RoomRevocationReady.class);
            Mockito.verify(events).publishEvent(event.capture());
            assertTrue(redis.getScoredSortedSet(RoomRedisKeys.BASE + "heartbeat:revoke").contains(event.getValue().task()));
            assertFalse(members.snapshots.online(number, user));
            var next = new RoomSessionCommand(number, user, "device", "next", "REGULAR", "NORMAL");
            members.sessionStore.join(number, next, "next", "456", null);
            members.sessionStore.confirm(number, next, "next");
            removal.evictOriginal(task.getValue());
            assertEquals("next", members.snapshots.onlineSession(number, user));
            members.cleanupStore.close(number);
        } finally {
            redis.shutdown();
        }
    }

    /** 通知广播包含显式空值，不返回密码或未公开的封面对象键。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void publicDeltaAndRetryWithoutSubscribers() throws Exception {
        var redis = localRedis();
        try {
            String number = "0315203";
            var room = new RoomInfoDO();
            room.setRoomNo(number);
            room.setStatus("ACTIVE");
            room.setSeatCount(12);
            room.setPasswordHash("secret");
            room.setCoverKey("private");
            room.setRoomName("Night");
            room.setIntroduction("hello");
            room.setBackgroundKey("blue");
            room.setCountryCode("SA");
            room.setSeatMode("QUEUE");
            room.setQueueMode("MANUAL");
            room.setAccessType("PASSWORD");
            var rooms = Mockito.mock(RoomInfoMapper.class);
            Mockito.when(rooms.getByRoomNo(number)).thenReturn(room);
            var publisher = new RoomEventDelivery();
            // 未通过审核的原图必须替换为运营默认图。背景图的键和地址都允许公开。
            var settings = Mockito.mock(com.voice.room.service.RoomSettingService.class);
            var defaults = new com.voice.room.model.RoomSetting();
            defaults.setDefaultRoomCoverKey("public");
            Mockito.when(settings.cached()).thenReturn(defaults);
            var storage = Mockito.mock(com.voice.infrastructure.media.MediaStorageService.class);
            Mockito.when(storage.publicUrl("public")).thenReturn("https://cdn.example.invalid/public");
            Mockito.when(storage.publicUrl("blue")).thenReturn("https://cdn.example.invalid/blue");
            ReflectionTestUtils.setField(publisher, "resources", Mockito.mock(com.voice.user.service.MediaResourceService.class));
            ReflectionTestUtils.setField(publisher, "settings", settings);
            ReflectionTestUtils.setField(publisher, "storage", storage);
            var tasks = Mockito.mock(RoomEventTaskMapper.class);
            var presence = Mockito.mock(UserPresenceService.class);
            Mockito.when(presence.pushChannel()).thenReturn("delta-test");
            ReflectionTestUtils.setField(publisher, "json", json);
            ReflectionTestUtils.setField(publisher, "presence", presence);
            ReflectionTestUtils.setField(publisher, "tasks", tasks);
            ReflectionTestUtils.setField(publisher, "rooms", rooms);
            ReflectionTestUtils.setField(publisher, "redis", redis);
            var task = new RoomEventTaskDO();
            task.setRoomNo(number);
            task.setId(15L);
            task.setEventType("ROOM_INFO_CHANGED");
            Mockito.when(tasks.claim(Mockito.eq(15L), Mockito.any(), Mockito.any())).thenReturn(1, 1, 0);
            Mockito.when(tasks.owned(Mockito.eq(15L), Mockito.any())).thenReturn(task);
            var fields = List.of("announcement", "seatCount", "roomName", "introduction", "coverUrl", "backgroundKey",
                    "backgroundUrl", "countryCode", "seatMode", "queueMode", "accessType");
            task.setChangedFields(String.join(",", fields));
            redis.getMap(RoomRedisKeys.members(number)).put("12345678", "member");
            publisher.publish(15L);
            Mockito.verify(tasks, Mockito.never()).completeOwned(Mockito.anyLong(), Mockito.any());
            var received = new java.util.concurrent.CompletableFuture<String>();
            redis.getTopic(RoomRedisKeys.channel("delta-test")).addListener(String.class,
                    (channel, body) -> received.complete(body));
            publisher.publish(15L);
            var frame = json.readTree(received.get(3, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals("ROOM_INFO_CHANGED", frame.path("eventType").asText());
            var data = frame.path("data");
            assertEquals(json.valueToTree(fields), data.path("changedFields"));
            assertEquals("Night", data.path("roomName").asText());
            assertEquals("hello", data.path("introduction").asText());
            assertEquals("https://cdn.example.invalid/public", data.path("coverUrl").asText());
            assertEquals("blue", data.path("backgroundKey").asText());
            assertEquals("https://cdn.example.invalid/blue", data.path("backgroundUrl").asText());
            assertEquals("SA", data.path("countryCode").asText());
            assertEquals("QUEUE", data.path("seatMode").asText());
            assertEquals("MANUAL", data.path("queueMode").asText());
            assertEquals("PASSWORD", data.path("accessType").asText());
            assertTrue(data.path("announcement").isNull());
            assertEquals(12, data.path("seatCount").asInt());
            assertFalse(data.has("passwordHash"));
            assertFalse(data.has("coverKey"));
            // 已由补偿完成的任务，迟到的即时线程不能再读房间、广播或删除。
            publisher.publish(15L);
            Mockito.verify(rooms, Mockito.times(2)).getByRoomNo(number);
            Mockito.verify(tasks).completeOwned(Mockito.eq(15L), Mockito.any());
            redis.getKeys().delete(RoomRedisKeys.members(number));
        } finally {
            redis.shutdown();
        }
    }

    /** 模拟准入检查已回填的黑名单缓存。 */
    private static void allow(Fixture store, RoomSessionCommand user) {
        var redis = store.redis;
        redis.getSet(RoomRedisKeys.BASE + user.roomNo() + ":blacklist").add("ready");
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
                () -> storeReturning("invalid").sessionStore.confirm("0123456", user, "sid")).errorCode());
        assertEquals(ErrorCode.BUSY, assertThrows(BizException.class,
                () -> storeReturning("busy").sessionStore.confirm("0123456", user, "sid")).errorCode());
        assertThrows(IllegalStateException.class, () -> storeReturning("null").sessionStore.confirm("0123456", user, "sid"));
        assertThrows(IllegalStateException.class, () -> storeReturning("{").sessionStore.confirm("0123456", user, "sid"));
        var offline = Mockito.mock(RedissonClient.class);
        Mockito.when(offline.createBatch()).thenThrow(new org.redisson.client.RedisException("down"));
        Mockito.when(offline.getMap(RoomRedisKeys.user("87654321")))
                .thenThrow(new org.redisson.client.RedisException("down"));
        assertEquals(ErrorCode.ROOM_UNAVAILABLE, assertThrows(BizException.class,
                () -> store(offline).snapshots.currentRoomNo("87654321")).errorCode());
        assertEquals(ErrorCode.ROOM_UNAVAILABLE, assertThrows(BizException.class,
                () -> store(offline).snapshots.previews(List.of("0123456"))).errorCode());
        var broken = storeReturning("{\"roomRole\":\"private-value\"}");
        var error = assertThrows(IllegalStateException.class, () -> broken.sessionStore.confirm("0123456", user, "sid"));
        assertFalse(error.getMessage().contains("private-value"));
        assertNull(error.getCause());
    }

    /** 在 Redisson 返回处模拟脚本结果，验证真实的状态分支和 JSON 解析顺序。 */
    private Fixture storeReturning(String reply) {
        var redis = Mockito.mock(RedissonClient.class);
        var script = Mockito.mock(RScript.class, invocation -> reply);
        Mockito.when(redis.getScript()).thenReturn(script);
        return store(redis);
    }

    /** 使用同一个隔离客户端组装各职责，跨组件覆盖会话和名单一致性。 */
    private Fixture store(RedissonClient redis) {
        var presence = Mockito.mock(UserPresenceService.class);
        Mockito.when(presence.pushChannel()).thenReturn("test-push");
        var sessions = new RoomSessionStore();
        var cleanup = new RoomCleanupStore();
        var roles = new RoomRoleCache();
        var access = new RoomAccessCache();
        var delivery = new RoomEventDelivery();
        for (Object bean : List.of(sessions, cleanup, roles, access, delivery)) {
            ReflectionTestUtils.setField(bean, "redis", redis);
        }
        for (Object bean : List.of(sessions, cleanup, delivery)) {
            ReflectionTestUtils.setField(bean, "presence", presence);
        }
        ReflectionTestUtils.setField(sessions, "json", json);
        var snapshots = new RoomSnapshots(redis);
        return new Fixture(redis, presence, sessions, cleanup, roles, access, new RoomRoster(redis), snapshots,
                new RoomOnlineIndex(redis, snapshots), delivery);
    }

    /**
     * 跨组件 Redis 回归所需的真实读写对象。
     *
     * @author scx
     */
    private record Fixture(RedissonClient redis, UserPresenceService presence, RoomSessionStore sessionStore,
                           RoomCleanupStore cleanupStore, RoomRoleCache roleCache, RoomAccessCache accessCache,
                           RoomRoster roster, RoomSnapshots snapshots, RoomOnlineIndex onlineIndex,
                           RoomEventDelivery delivery) {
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

    /** 角色改变立即使旧游标失效，回填和异步补发不能重复推进成员版本。 */
    @Test
    @EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
    void invalidatesCursorBeforeRoleBroadcast() {
        var redis = localRedis();
        String room = "0239921";
        String user = "88880012";
        String version = RoomRedisKeys.BASE + room + ":memberVersion";
        try {
            var members = store(redis);
            long before = redis.getAtomicLong(version).get();
            members.roleCache.invalidateAdmins(room);
            assertEquals(before + 1, redis.getAtomicLong(version).get());
            members.roleCache.cacheAdmins(room, List.of(user));
            members.delivery.publishRole(room, user, RoomRole.ADMIN);
            // 房内有人且没有 WS 订阅者时需重试。已反转的旧通知无须再投递。
            var roster = redis.getMap(RoomRedisKeys.members(room));
            roster.put(user, "member");
            try {
                assertEquals(ErrorCode.BUSY, assertThrows(BizException.class,
                        () -> members.delivery.publishRole(room, user, RoomRole.ADMIN)).errorCode());
                members.delivery.publishRole(room, user, RoomRole.MEMBER);
            } finally {
                roster.remove(user);
            }
            assertEquals(before + 1, redis.getAtomicLong(version).get());
        } finally {
            redis.getKeys().delete(version, RoomRedisKeys.admins(room), RoomRedisKeys.BASE + room + ":version");
            redis.shutdown();
        }
    }
}
