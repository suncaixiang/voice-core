package com.voice.room.service.impl;

import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.model.RoomSetting;
import com.voice.room.service.RoomSettingService;
import com.voice.common.error.ErrorCode;
import com.voice.common.error.BizException;
import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.enums.RoomOperationType;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomMemberListView;
import com.voice.room.model.RoomMemberPageView;
import com.voice.room.model.RoomMemberView;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionCallback;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证管理员授权、会话隔离和成员名单的业务规则。
 *
 * @author scx
 */
class RoomMemberServiceImplTest {
    /** 手动推进异步队列，验证提交线程不领取任务。 */
    private final java.util.Queue<Runnable> pending = new java.util.ArrayDeque<>();

    /** 捕获任务，与提交线程分开验证。 */
    @org.junit.jupiter.api.BeforeEach
    void captureTasks() {
        var tasks = org.mockito.Mockito.mock(com.voice.user.manager.CommittedTasks.class);
        org.springframework.test.util.ReflectionTestUtils.setField(lifecycle, "tasks", tasks);
        org.mockito.Mockito.doAnswer(call -> pending.add(call.getArgument(0)))
                .when(tasks).closeRoom(org.mockito.ArgumentMatchers.any());
    }

    /** 模拟数据库中的房间设置。 */
    private final RoomSetting defaults = new RoomSetting();
    private final RoomMemberServiceImpl service = new RoomMemberServiceImpl();
    /** 校验只对指定的在线会话执行踢出操作。 */
    private final RoomRemovalService removals = mock(RoomRemovalService.class);
    /** 房间操作记录不得暴露会话编号。 */
    private final RoomOperationLogService history = mock(RoomOperationLogService.class);
    private final RoomSessionServiceImpl sessions = new RoomSessionServiceImpl();
    private final RoomPasswordServiceImpl passwordService = new RoomPasswordServiceImpl();
    /** 核对事务内登记的角色事件。 */
    private final RoomEventPublisher publisher = mock(RoomEventPublisher.class);
    private final RoomAdminServiceImpl admins = new RoomAdminServiceImpl();
    private final RoomLifecycleServiceImpl lifecycle = new RoomLifecycleServiceImpl();
    private final RoomMemberProfiles profiles = new RoomMemberProfiles();
    private final RoomInfoMapper rooms = mock(RoomInfoMapper.class);
    private final RoomAdminMapper relations = mock(RoomAdminMapper.class);
    private final UserAccountMapper accounts = mock(UserAccountMapper.class);
    /** 登录对应的房间会话。 */
    private final RoomSessionStore sessionStore = mock(RoomSessionStore.class);
    /** 房主和管理员缓存。 */
    private final RoomRoleCache roleCache = mock(RoomRoleCache.class);
    /** 进房准入方式缓存。 */
    private final RoomAccessCache accessCache = mock(RoomAccessCache.class);
    /** 房间准入关闭和成员清理。 */
    private final RoomCleanupStore cleanupStore = mock(RoomCleanupStore.class);
    /** 成员和管理员名单。 */
    private final RoomRoster roster = mock(RoomRoster.class);
    /** 在线状态和头像快照。 */
    private final RoomSnapshots snapshots = mock(RoomSnapshots.class);

    @BeforeEach
    void setup() {
        TransactionTemplate transactions = mock(TransactionTemplate.class);
        when(transactions.execute(any())).thenAnswer(i -> ((TransactionCallback<?>) i.getArgument(0)).doInTransaction(null));
        org.mockito.Mockito.doCallRealMethod().when(transactions).executeWithoutResult(any());
        var passwords = new RoomPasswords();
        ReflectionTestUtils.setField(passwordService, "publisher", mock(RoomEventPublisher.class));
        ReflectionTestUtils.setField(passwordService, "history", mock(RoomOperationLogService.class));
        ReflectionTestUtils.setField(admins, "publisher", publisher);
        ReflectionTestUtils.setField(admins, "history", mock(RoomOperationLogService.class));
        ReflectionTestUtils.setField(sessions, "passwords", passwords);
        ReflectionTestUtils.setField(passwordService, "passwords", passwords);
        // 业务测试穿过真实准入规则和快照组件，只隔离数据库及 Redis。
        RoomAccessPolicy access = new RoomAccessPolicy();
        var settings = mock(RoomSettingService.class);
        defaults.setAdminLimit(10);
        when(settings.get()).thenReturn(defaults);
        ReflectionTestUtils.setField(access, "blacklist", mock(RoomBlacklistStore.class));
        ReflectionTestUtils.setField(lifecycle, "blocks", mock(com.voice.room.dao.RoomBlacklistMapper.class));
        ReflectionTestUtils.setField(access, "settings", settings);
        ReflectionTestUtils.setField(access, "rooms", rooms);
        ReflectionTestUtils.setField(access, "sessionStore", sessionStore);
        ReflectionTestUtils.setField(access, "snapshots", snapshots);
        ReflectionTestUtils.setField(access, "accounts", accounts);
        RoomMemberSnapshot snapshot = new RoomMemberSnapshot();
        ReflectionTestUtils.setField(snapshot, "blacklist", mock(RoomBlacklistStore.class));
        ReflectionTestUtils.setField(snapshot, "transactions", transactions);
        ReflectionTestUtils.setField(snapshot, "relations", relations);
        ReflectionTestUtils.setField(snapshot, "roleCache", roleCache);
        ReflectionTestUtils.setField(snapshot, "accessCache", accessCache);
        ReflectionTestUtils.setField(access, "snapshot", snapshot);
        ReflectionTestUtils.setField(access, "relations", relations);
        ReflectionTestUtils.setField(sessions, "access", access);
        ReflectionTestUtils.setField(passwordService, "access", access);
        ReflectionTestUtils.setField(admins, "access", access);
        ReflectionTestUtils.setField(sessions, "snapshot", snapshot);
        ReflectionTestUtils.setField(admins, "snapshot", snapshot);
        ReflectionTestUtils.setField(service, "snapshot", snapshot);
        ReflectionTestUtils.setField(service, "access", access);
        ReflectionTestUtils.setField(service, "removals", removals);
        ReflectionTestUtils.setField(service, "history", history);
        ReflectionTestUtils.setField(sessions, "rooms", rooms);
        ReflectionTestUtils.setField(passwordService, "rooms", rooms);
        ReflectionTestUtils.setField(lifecycle, "rooms", rooms);
        when(rooms.active("1234567")).thenReturn(true);
        ReflectionTestUtils.setField(passwordService, "transactions", transactions);
        ReflectionTestUtils.setField(admins, "transactions", transactions);
        ReflectionTestUtils.setField(admins, "relations", relations);
        ReflectionTestUtils.setField(lifecycle, "relations", relations);
        ReflectionTestUtils.setField(profiles, "accounts", accounts);
        ReflectionTestUtils.setField(sessions, "sessionStore", sessionStore);
        ReflectionTestUtils.setField(passwordService, "accessCache", accessCache);
        ReflectionTestUtils.setField(admins, "roleCache", roleCache);
        ReflectionTestUtils.setField(admins, "roster", roster);
        ReflectionTestUtils.setField(admins, "snapshots", snapshots);
        ReflectionTestUtils.setField(lifecycle, "cleanupStore", cleanupStore);
        ReflectionTestUtils.setField(service, "roster", roster);
        ReflectionTestUtils.setField(snapshot, "rooms", rooms);
        ReflectionTestUtils.setField(service, "profiles", profiles);
        ReflectionTestUtils.setField(admins, "profiles", profiles);
        // 默认模拟房主会话仍然有效。
        when(sessionStore.verify("1234567", operator("10000000"))).thenReturn(
                new com.voice.room.model.RoomSessionView("1234567", "sid", RoomRole.OWNER, true, 1, 1, 1, null, null, null, null));
        RoomInfoDO room = new RoomInfoDO();
        room.setOwnerUserId("10000000");
        room.setRoomNo("1234567");
        room.setStatus("ACTIVE");
        room.setAccessType("OPEN");
        when(rooms.lock("1234567")).thenReturn(room);
    }

    /** 房主可踢出管理员，保留任命和角色缓存，不允许踢自己或离房目标。 */
    @Test
    void ownerCanKickAdminWithoutRevokingRole() {
        var owner = operator("10000000");
        String target = "20000000";
        when(relations.isAdmin(owner.roomNo(), target)).thenReturn(true);
        when(snapshots.onlineSession(owner.roomNo(), target)).thenReturn("original", (String) null);
        service.kick(owner, target);
        verify(removals).kick(owner, target, "original");
        verify(history).record(rooms.lock(owner.roomNo()), owner.userId(), RoomOperationType.KICK,
                null, java.util.Map.of("userId", target));
        assertEquals(ErrorCode.ROOM_PERMISSION_DENIED, assertThrows(BizException.class,
                () -> service.kick(owner, owner.userId())).errorCode());
        assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, assertThrows(BizException.class,
                () -> service.kick(owner, target)).errorCode());
        verify(relations, never()).remove(any(), any());
        org.mockito.Mockito.verifyNoMoreInteractions(removals, history);
        org.mockito.Mockito.verifyNoInteractions(roleCache, publisher);
    }

    /** 管理员权限按锁内数据库结果复核，普通成员与游客无需额外的正式账号资格。 */
    @Test
    void adminCanOnlyKickNonManagersWhileAuthorized() {
        var admin = operator("20000000");
        String room = admin.roomNo();
        when(sessionStore.verify(room, admin)).thenReturn(new com.voice.room.model.RoomSessionView(
                room, admin.sessionId(), RoomRole.ADMIN, true, 3, 1, 1, null, null, null, null));
        when(relations.isAdmin(room, admin.userId())).thenReturn(true);
        when(relations.isAdmin(room, "20000001")).thenReturn(true);
        for (String id : List.of("10000000", "20000001", admin.userId())) {
            assertEquals(ErrorCode.ROOM_PERMISSION_DENIED, assertThrows(BizException.class,
                    () -> service.kick(admin, id)).errorCode());
        }
        org.mockito.Mockito.verifyNoInteractions(removals, history);
        when(snapshots.onlineSession(room, "30000000")).thenReturn("guest");
        service.kick(admin, "30000000");
        verify(removals).kick(admin, "30000000", "guest");
        // 会话里仍是管理员，等待行锁期间数据库已撤权。
        when(relations.isAdmin(room, admin.userId())).thenReturn(false);
        assertEquals(ErrorCode.ROOM_PERMISSION_DENIED, assertThrows(BizException.class,
                () -> service.kick(admin, "30000000")).errorCode());
        org.mockito.Mockito.verifyNoMoreInteractions(removals);
        org.mockito.Mockito.verifyNoInteractions(accounts);
    }

    /** 即使绕过 HTTP 拦截器，普通成员和带有旧管理角色的游客也不能踢人。 */
    @Test
    void kickRequiresRegularManagerInCore() {
        var member = operator("30000000");
        var guest = new RoomSessionCommand("1234567", "10000000", "login", "sid", "GUEST", "NORMAL");
        when(sessionStore.verify(member.roomNo(), member)).thenReturn(new com.voice.room.model.RoomSessionView(
                member.roomNo(), member.sessionId(), RoomRole.MEMBER, true, 3, 1, 1, null, null, null, null));
        when(sessionStore.verify(guest.roomNo(), guest)).thenReturn(new com.voice.room.model.RoomSessionView(
                guest.roomNo(), guest.sessionId(), RoomRole.OWNER, true, 3, 1, 1, null, null, null, null));
        for (var actor : List.of(member, guest)) {
            assertEquals(ErrorCode.ROOM_PERMISSION_DENIED, assertThrows(BizException.class,
                    () -> service.kick(actor, "40000000")).errorCode());
        }
        org.mockito.Mockito.verifyNoInteractions(snapshots, removals, history);
    }

    /** 房主设置密码时保留前导零，摘要绑定房间。 */
    @Test
    void ownerSetsPassword() {
        when(rooms.changePassword(any(), any(), any(), any())).thenReturn(1);
        passwordService.setPassword(operator("10000000"), "0123");
        var hash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(rooms).changePassword(org.mockito.ArgumentMatchers.eq("1234567"),
                org.mockito.ArgumentMatchers.eq("PASSWORD"), hash.capture(), any());
        verify(accessCache).invalidateAccess("1234567");
        verify(roleCache, never()).invalidateAdmins(any());
        var row = rooms.lock("1234567");
        row.setPasswordHash(hash.getValue());
        row.setAccessType("PASSWORD");
        var passwords = (RoomPasswords) ReflectionTestUtils.getField(passwordService, "passwords");
        assertEquals("pass", passwords.verify(row, "0123"));
        assertEquals("fail", passwords.verify(row, "0124"));
        row.setPasswordHash(passwords.hash("1234567", "3456"));
        assertEquals("fail", passwords.verify(row, "0123"));
        assertEquals("pass", passwords.verify(row, "3456"));
        assertThrows(BizException.class, () -> passwordService.setPassword(operator("10000000"), "123"));
    }

    /** 密码房仅修改密码时不影响准入缓存和管理员名单。 */
    @Test
    void changingPasswordKeepsCaches() {
        rooms.lock("1234567").setAccessType("PASSWORD");
        when(rooms.changePassword(any(), any(), any(), any())).thenReturn(1);
        passwordService.setPassword(operator("10000000"), "3456");
        verify(rooms).changePassword(any(), any(), any(), any());
        verify(accessCache, never()).invalidateAccess(any());
        verify(roleCache, never()).invalidateAdmins(any());
    }

    /** 房主信息失效时，已确认会话只回填房主。 */
    @Test
    void reloadsOwnerWithoutQueryingAdmins() {
        var owner = operator("10000000");
        var row = rooms.lock("1234567");
        var session = sessionStore.verify("1234567", owner);
        when(roleCache.adminsReady("1234567")).thenReturn(true);
        when(sessionStore.currentRoomNo("10000000", "login")).thenReturn("1234567");
        when(sessionStore.verify("1234567", owner)).thenThrow(new BizException(com.voice.common.error.ErrorCode.BUSY))
                .thenReturn(session);
        assertEquals(session, sessions.requireSession(owner));
        verify(roleCache).cacheOwner("1234567", row.getOwnerUserId());
        verify(accessCache, never()).accessReady(any());
        verify(accessCache, never()).cacheAccess(any(), any());
        verify(relations, never()).admins(any());
        verify(roleCache, never()).cacheAdmins(any(), any());
    }

    /** 进房确认遇到准入缓存缺失时只补齐准入方式。 */
    @Test
    void reloadsOnlyMissingAccess() {
        var owner = operator("10000000");
        var session = sessionStore.verify("1234567", owner);
        when(roleCache.ownerReady("1234567")).thenReturn(true);
        when(roleCache.adminsReady("1234567")).thenReturn(true);
        when(sessionStore.confirm("1234567", owner, owner.sessionId()))
                .thenThrow(new BizException(com.voice.common.error.ErrorCode.BUSY)).thenReturn(session);
        assertEquals(session, sessions.confirm(owner));
        verify(accessCache).cacheAccess("1234567", "OPEN");
        verify(roleCache, never()).cacheOwner(any(), any());
        verify(relations, never()).admins(any());
    }

    /** 管理员撤权后即使缓存仍显示管理员也不得改密。 */
    @Test
    void adminCanRemoveOnlyWhileAuthorized() {
        var admin = operator("20000000");
        when(sessionStore.verify("1234567", admin)).thenReturn(new com.voice.room.model.RoomSessionView(
                "1234567", "sid", RoomRole.ADMIN, true, 1, 1, 1, null, null, null, null));
        when(relations.isAdmin("1234567", "20000000")).thenReturn(true, false);
        rooms.lock("1234567").setAccessType("PASSWORD");
        when(rooms.changePassword(any(), any(), any(), any())).thenReturn(1);
        passwordService.removePassword(admin);
        verify(accessCache).invalidateAccess("1234567");
        verify(roleCache, never()).invalidateAdmins(any());
        verify(rooms).changePassword(org.mockito.ArgumentMatchers.eq("1234567"),
                org.mockito.ArgumentMatchers.eq("OPEN"), org.mockito.ArgumentMatchers.isNull(), any());
        assertThrows(BizException.class, () -> passwordService.setPassword(admin, "0123"));
    }

    /** 已解散房间和非正常正式账号都不能沿用 Redis 里的旧会话。 */
    @Test
    void checksActiveRoomAndAccountBeforeRedisVerification() {
        var user = operator("20000000");
        when(sessionStore.currentRoomNo("20000000", "login")).thenReturn("1234567");
        when(rooms.active("1234567")).thenReturn(false, true);
        assertEquals(com.voice.common.error.ErrorCode.NOT_FOUND,
                assertThrows(BizException.class, () -> sessions.requireSession(user)).errorCode());
        var banned = new RoomSessionCommand("1234567", "20000000", "login", "sid", "REGULAR", "BANNED");
        assertEquals(com.voice.common.error.ErrorCode.ROOM_PERMISSION_DENIED,
                assertThrows(BizException.class, () -> sessions.requireSession(banned)).errorCode());
        verify(sessionStore, never()).verify(any(), any());
    }

    /** 角色变化重读名单即可，不加载数据库行锁。 */
    @Test
    void changedRolesRetryWithoutLock() {
        when(roster.admins("1234567")).thenThrow(new BizException(ErrorCode.ROOM_LIST_CHANGED))
                .thenReturn(new RoomMemberListView(0, 1, 1, List.of()));
        admins.admins("1234567");
        verify(rooms, never()).lock(any());
        verify(roster, org.mockito.Mockito.times(2)).admins("1234567");
    }

    /** 首次检查通过后缓存被删除，需要重新检查名单再重试一次。 */
    @Test
    void admissionReloadsBlacklistBeforeRetry() {
        var snapshot = new RoomMemberSnapshot();
        var blacklist = mock(RoomBlacklistStore.class);
        ReflectionTestUtils.setField(snapshot, "blacklist", blacklist);
        org.mockito.Mockito.doThrow(new BizException(ErrorCode.ROOM_BLACKLISTED))
                .when(blacklist).requireAllowed("1234567", "30000000");
        assertEquals(ErrorCode.ROOM_BLACKLISTED, assertThrows(BizException.class,
                () -> snapshot.admit("1234567", "30000000", () -> {
                    throw new BizException(ErrorCode.BUSY);
                })).errorCode());
    }

    /** 缓存未就绪最多重试一次，不能无限重放同一操作。 */
    @Test
    void retriesSnapshotOnce() {
        when(roleCache.adminsReady("1234567")).thenReturn(true);
        when(roster.admins("1234567")).thenThrow(new BizException(com.voice.common.error.ErrorCode.BUSY));
        assertThrows(BizException.class, () -> admins.admins("1234567"));
        verify(roster, org.mockito.Mockito.times(2)).admins("1234567");
    }

    /** WS 资料版本前进但成员未变，旧游标继续可用。 */
    @Test
    void infoChangeKeepsMemberCursor() {
        var row = new RoomMemberView("10000000", null, null, RoomRole.OWNER, true, 1L);
        when(roster.members("1234567", 0, 2)).thenReturn(new RoomMemberListView(2, 8, 3, List.of(row, row)));
        String cursor = service.list("1234567", null, 1).nextCursor();
        when(roster.members("1234567", 1, 2)).thenReturn(new RoomMemberListView(2, 9, 3, List.of(row)));
        assertEquals(9L, service.list("1234567", cursor, 1).version());
    }

    @Test
    void refusesChangedSnapshot() {
        when(roleCache.adminsReady("1234567")).thenReturn(true);
        RoomMemberView row = new RoomMemberView("10000000", null, null, RoomRole.OWNER, true, 1L);
        when(roster.members("1234567", 0, 2)).thenReturn(new RoomMemberListView(2, 8, 8, List.of(row, row)));
        String cursor = service.list("1234567", null, 1).nextCursor();
        when(roster.members("1234567", 1, 2)).thenReturn(new RoomMemberListView(1, 9, 9, List.of()));
        assertEquals(com.voice.common.error.ErrorCode.ROOM_LIST_CHANGED,
                assertThrows(BizException.class, () -> service.list("1234567", cursor, 1)).errorCode());
    }

    @Test
    void closesOnlyAfterCommit() {
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            when(rooms.dissolve(org.mockito.ArgumentMatchers.eq("1234567"), any())).thenReturn(1);
            lifecycle.close("1234567");
            verify(cleanupStore, never()).beginClose(any());
            verify(cleanupStore, never()).close(any());
            when(rooms.claimClose(org.mockito.ArgumentMatchers.eq("1234567"), any())).thenReturn(1);
            org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                    .forEach(org.springframework.transaction.support.TransactionSynchronization::afterCommit);
            verify(cleanupStore).beginClose("1234567");
            verify(cleanupStore, never()).close(any());
            pending.remove().run();
            verify(cleanupStore).close("1234567");
            verify(rooms).finishClose("1234567");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void deniesOtherOperatorsAndSelf() {
        assertThrows(BizException.class, () -> admins.removeAdmin(operator("20000000"), "30000000"));
        assertThrows(BizException.class, () -> admins.addAdmin(operator("10000000"), "10000000"));
        verify(relations, never()).admins("1234567");
    }

    /** 调小上限后已任命的管理员仍可保留或移除，不能再占用新名额。 */
    @Test
    void loweredLimitOnlyBlocksNewGrants() {
        defaults.setAdminLimit(1);
        when(relations.isAdmin("1234567", "30000000")).thenReturn(true);
        when(relations.countAdmins("1234567")).thenReturn(2);
        when(roleCache.adminsReady("1234567")).thenReturn(true);
        var owner = operator("10000000");
        admins.addAdmin(owner, "30000000");
        assertEquals(ErrorCode.ROOM_ADMIN_LIMIT, assertThrows(BizException.class,
                () -> admins.addAdmin(owner, "40000000")).errorCode());
        admins.removeAdmin(owner, "30000000");
        verify(relations).remove("1234567", "30000000");
        verify(relations, never()).add(any(), any(), any());
    }

    /** 模拟数据库上调名额，确认新增时不再按默认值二次限制。 */
    @Test
    void usesCurrentDatabaseLimitForNewGrants() {
        when(relations.countAdmins("1234567")).thenReturn(10);
        var owner = operator("10000000");
        assertEquals(ErrorCode.ROOM_ADMIN_LIMIT, assertThrows(BizException.class,
                () -> admins.addAdmin(owner, "30000000")).errorCode());

        defaults.setAdminLimit(11);
        UserAccountDO target = new UserAccountDO();
        target.setAccountType("REGULAR");
        target.setStatus("NORMAL");
        when(accounts.lockRelationAccount("30000000")).thenReturn(target);
        when(snapshots.online("1234567", "30000000")).thenReturn(true);
        when(roleCache.adminsReady("1234567")).thenReturn(true);
        admins.addAdmin(owner, "30000000");
        verify(relations).add("1234567", "30000000", "10000000");
        verify(publisher).roleChanged("1234567", "30000000", RoomRole.ADMIN);
    }

    /** 任命与注销按账号、房间顺序互斥，锁内发现已注销时禁止新增授权。 */
    @Test
    void cancelledTargetCannotBecomeAdmin() {
        var target = new UserAccountDO();
        target.setAccountType("REGULAR");
        target.setStatus("CANCELLED");
        when(accounts.lockRelationAccount("30000000")).thenReturn(target);
        when(snapshots.online("1234567", "30000000")).thenReturn(true);
        assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, assertThrows(BizException.class,
                () -> admins.addAdmin(operator("10000000"), "30000000")).errorCode());
        verify(relations, never()).add(any(), any(), any());
    }

    @Test
    void deniesGuestAndOfflineAccounts() {
        UserAccountDO target = new UserAccountDO();
        target.setStatus("NORMAL");
        target.setAccountType("GUEST");
        when(accounts.lockRelationAccount("30000000")).thenReturn(target);
        assertThrows(BizException.class, () -> admins.addAdmin(operator("10000000"), "30000000"));
        target.setAccountType("REGULAR");
        assertThrows(BizException.class, () -> admins.addAdmin(operator("10000000"), "30000000"));
        verify(relations, never()).add("1234567", "30000000", "10000000");
    }

    @Test
    void removesOfflineAdminWithoutLookingUpAccount() {
        when(relations.isAdmin("1234567", "30000000")).thenReturn(true);
        when(roleCache.adminsReady("1234567")).thenReturn(true);
        admins.removeAdmin(operator("10000000"), "30000000");
        verify(relations).remove("1234567", "30000000");
        verify(roleCache).invalidateAdmins("1234567");
        verify(relations, never()).countAdmins(any());
        verify(publisher).roleChanged("1234567", "30000000", RoomRole.MEMBER);
        verify(accounts, never()).lockRelationAccount(any());
    }

    @Test
    void duplicateGrantDoesNotBroadcastOrInsert() {
        when(relations.isAdmin("1234567", "30000000")).thenReturn(true);
        when(roleCache.adminsReady("1234567")).thenReturn(true);
        admins.addAdmin(operator("10000000"), "30000000");
        verify(relations, never()).add(any(), any(), any());
        verify(publisher, never()).roleChanged(any(), any(), any());
    }

    @Test
    void usesDefaultPageAndPreservesRoleOrderAcrossBatchLookup() {
        when(roleCache.adminsReady("1234567")).thenReturn(true);
        RoomMemberView owner = new RoomMemberView("10000000", null, null, RoomRole.OWNER, true, 2L);
        RoomMemberView guest = new RoomMemberView("30000000", null, null, RoomRole.MEMBER, true, 1L);
        // 多取一条，首页偏移 0，条数 21。
        when(roster.members("1234567", 0, 21)).thenReturn(new RoomMemberListView(2, 8, 8, List.of(owner, guest)));
        UserAccountDO account = new UserAccountDO();
        account.setUserId("30000000");
        account.setAccountType("GUEST");
        account.setNickname("Nora");
        when(accounts.listMemberProfiles(List.of("10000000", "30000000"))).thenReturn(List.of(account));
        RoomMemberPageView result = service.list("1234567", null, null);
        assertEquals(8, result.version());
        assertNull(result.nextCursor());
        assertEquals(owner.userId(), result.items().getFirst().userId());
        assertEquals("Nora", result.items().getLast().nickname());
        assertEquals(RoomRole.GUEST, result.items().getLast().roomRole());
    }

    /** 构造同一房间内不同操作人的登录和房间会话。 */
    private RoomSessionCommand operator(String userId) {
        return new RoomSessionCommand("1234567", userId, "login", "room-session", "REGULAR", "NORMAL");
    }

    /** 进房请求已通过鉴权但等待账号行锁期间完成了转正，旧游客不能重新申请。 */
    @Test
    void guestCannotReenterAfterUpgrade() {
        var guest = new RoomSessionCommand("1234567", "30000000", "old", null, "GUEST", "NORMAL");
        var logins = mock(com.voice.user.manager.LoginSessions.class);
        var manager = mock(org.springframework.transaction.PlatformTransactionManager.class);
        ReflectionTestUtils.setField(sessions, "rtc", mock(RoomRtc.class));
        ReflectionTestUtils.setField(sessions, "userTransactionManager", manager);
        ReflectionTestUtils.setField(sessions, "accounts", accounts);
        ReflectionTestUtils.setField(sessions, "loginSessions", logins);
        var current = new UserAccountDO();
        current.setAccountType("REGULAR");
        current.setStatus("NORMAL");
        when(accounts.lockRelationAccount(guest.userId())).thenReturn(current);
        assertEquals(ErrorCode.ROOM_PERMISSION_DENIED, assertThrows(BizException.class,
                () -> sessions.join(guest, null)).errorCode());
        current.setAccountType("GUEST");
        assertEquals(ErrorCode.SESSION_REVOKED, assertThrows(BizException.class,
                () -> sessions.join(guest, null)).errorCode());
        verify(sessionStore, never()).join(any(), any(), any(), any(), any(), any());
        // 正常游客仍可按原流程申请。
        when(logins.matchesCurrent(guest.userId(), "old")).thenReturn(true);
        sessions.join(guest, null);
        verify(sessionStore).join(any(), any(), any(), any(), any(), any());
    }

    @Test
    void staleRenewalCannotCreateAnotherSession() {
        when(sessionStore.currentRoomNo("10000000", "login")).thenReturn("7654321");
        assertThrows(BizException.class, () -> sessions.join(operator("10000000"), null));
        verify(sessionStore, never()).join(any(), any(), any(), any(), any(), any());
    }

    @Test
    void rechecksOwnerSessionBeforeCommittingRemoval() {
        RoomSessionCommand owner = operator("10000000");
        when(relations.isAdmin("1234567", "30000000")).thenReturn(true);
        when(sessionStore.verify("1234567", owner)).thenThrow(new BizException(com.voice.common.error.ErrorCode.BAD_REQUEST));
        assertThrows(BizException.class, () -> admins.removeAdmin(owner, "30000000"));
        verify(publisher, never()).roleChanged(any(), any(), any());
        verify(roleCache, never()).invalidateAdmins(any());
    }
}
