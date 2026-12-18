package com.voice.room.service.impl;

import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.model.RoomSetting;
import com.voice.room.service.RoomSettingService;
import com.voice.common.error.ErrorCode;
import com.voice.common.error.BizException;
import com.voice.room.dao.RoomAdminMapper;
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
    /** 模拟数据库中的房间设置。 */
    private final RoomSetting defaults = new RoomSetting();
    private final RoomMemberServiceImpl service = new RoomMemberServiceImpl();
    private final RoomSessionServiceImpl sessions = new RoomSessionServiceImpl();
    private final RoomPasswordServiceImpl passwordService = new RoomPasswordServiceImpl();
    private final RoomAdminServiceImpl admins = new RoomAdminServiceImpl();
    private final RoomLifecycleServiceImpl lifecycle = new RoomLifecycleServiceImpl();
    private final RoomMemberProfiles profiles = new RoomMemberProfiles();
    private final RoomInfoMapper rooms = mock(RoomInfoMapper.class);
    private final RoomAdminMapper relations = mock(RoomAdminMapper.class);
    private final UserAccountMapper accounts = mock(UserAccountMapper.class);
    private final RoomMemberStore store = mock(RoomMemberStore.class);

    @BeforeEach
    void setup() {
        TransactionTemplate transactions = mock(TransactionTemplate.class);
        when(transactions.execute(any())).thenAnswer(i -> ((TransactionCallback<?>) i.getArgument(0)).doInTransaction(null));
        org.mockito.Mockito.doCallRealMethod().when(transactions).executeWithoutResult(any());
        var passwords = new RoomPasswords();
        ReflectionTestUtils.setField(passwords, "secret", java.util.UUID.randomUUID().toString());
        ReflectionTestUtils.setField(sessions, "passwords", passwords);
        ReflectionTestUtils.setField(passwordService, "passwords", passwords);
        // 业务测试穿过真实准入规则和快照组件，只隔离数据库及 Redis。
        RoomAccessPolicy access = new RoomAccessPolicy();
        var settings = mock(RoomSettingService.class);
        defaults.setAdminLimit(10);
        when(settings.get()).thenReturn(defaults);
        ReflectionTestUtils.setField(access, "settings", settings);
        ReflectionTestUtils.setField(access, "rooms", rooms);
        ReflectionTestUtils.setField(access, "store", store);
        ReflectionTestUtils.setField(access, "accounts", accounts);
        RoomMemberSnapshot snapshot = new RoomMemberSnapshot();
        ReflectionTestUtils.setField(snapshot, "transactions", transactions);
        ReflectionTestUtils.setField(snapshot, "relations", relations);
        ReflectionTestUtils.setField(snapshot, "store", store);
        ReflectionTestUtils.setField(access, "snapshot", snapshot);
        ReflectionTestUtils.setField(access, "relations", relations);
        ReflectionTestUtils.setField(sessions, "access", access);
        ReflectionTestUtils.setField(passwordService, "access", access);
        ReflectionTestUtils.setField(admins, "access", access);
        ReflectionTestUtils.setField(sessions, "snapshot", snapshot);
        ReflectionTestUtils.setField(admins, "snapshot", snapshot);
        ReflectionTestUtils.setField(service, "snapshot", snapshot);
        ReflectionTestUtils.setField(sessions, "rooms", rooms);
        ReflectionTestUtils.setField(passwordService, "rooms", rooms);
        ReflectionTestUtils.setField(lifecycle, "rooms", rooms);
        when(rooms.active("1234567")).thenReturn(true);
        ReflectionTestUtils.setField(passwordService, "transactions", transactions);
        ReflectionTestUtils.setField(admins, "transactions", transactions);
        ReflectionTestUtils.setField(admins, "relations", relations);
        ReflectionTestUtils.setField(lifecycle, "relations", relations);
        ReflectionTestUtils.setField(profiles, "accounts", accounts);
        ReflectionTestUtils.setField(sessions, "store", store);
        ReflectionTestUtils.setField(passwordService, "store", store);
        ReflectionTestUtils.setField(admins, "store", store);
        ReflectionTestUtils.setField(lifecycle, "store", store);
        ReflectionTestUtils.setField(service, "store", store);
        ReflectionTestUtils.setField(snapshot, "rooms", rooms);
        ReflectionTestUtils.setField(service, "profiles", profiles);
        ReflectionTestUtils.setField(admins, "profiles", profiles);
        // 默认模拟房主会话仍然有效。
        when(store.verify("1234567", operator("10000000"))).thenReturn(
                new com.voice.room.model.RoomSessionView("1234567", "sid", RoomRole.OWNER, true, 1, 1, 1, null, null, null, null));
        RoomInfoDO room = new RoomInfoDO();
        room.setOwnerUserId("10000000");
        room.setRoomNo("1234567");
        room.setStatus("ACTIVE");
        room.setAccessType("OPEN");
        when(rooms.lock("1234567")).thenReturn(room);
    }

    /** 房主设置密码时保留前导零，摘要绑定房间。 */
    @Test
    void ownerSetsPassword() {
        when(rooms.changePassword(any(), any(), any(), any())).thenReturn(1);
        passwordService.setPassword(operator("10000000"), "0123");
        var hash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(rooms).changePassword(org.mockito.ArgumentMatchers.eq("1234567"),
                org.mockito.ArgumentMatchers.eq("PASSWORD"), hash.capture(), any());
        verify(store).invalidateAccess("1234567");
        verify(store, never()).invalidateAdmins(any());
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
        verify(store, never()).invalidateAccess(any());
        verify(store, never()).invalidateAdmins(any());
    }

    /** 房主信息失效时，已确认会话只回填房主。 */
    @Test
    void reloadsOwnerWithoutQueryingAdmins() {
        var owner = operator("10000000");
        var row = rooms.lock("1234567");
        var session = store.verify("1234567", owner);
        when(store.adminsReady("1234567")).thenReturn(true);
        when(store.currentRoomNo("10000000", "login")).thenReturn("1234567");
        when(store.verify("1234567", owner)).thenThrow(new BizException(com.voice.common.error.ErrorCode.BUSY))
                .thenReturn(session);
        assertEquals(session, sessions.requireSession(owner));
        verify(store).cacheOwner("1234567", row.getOwnerUserId());
        verify(store, never()).accessReady(any());
        verify(store, never()).cacheAccess(any(), any());
        verify(relations, never()).admins(any());
        verify(store, never()).cacheAdmins(any(), any());
    }

    /** 进房确认遇到准入缓存缺失时只补齐准入方式。 */
    @Test
    void reloadsOnlyMissingAccess() {
        var owner = operator("10000000");
        var session = store.verify("1234567", owner);
        when(store.ownerReady("1234567")).thenReturn(true);
        when(store.adminsReady("1234567")).thenReturn(true);
        when(store.confirm("1234567", owner, owner.sessionId()))
                .thenThrow(new BizException(com.voice.common.error.ErrorCode.BUSY)).thenReturn(session);
        assertEquals(session, sessions.confirm(owner));
        verify(store).cacheAccess("1234567", "OPEN");
        verify(store, never()).cacheOwner(any(), any());
        verify(relations, never()).admins(any());
    }

    /** 管理员撤权后即使缓存仍显示管理员也不得改密。 */
    @Test
    void adminCanRemoveOnlyWhileAuthorized() {
        var admin = operator("20000000");
        when(store.verify("1234567", admin)).thenReturn(new com.voice.room.model.RoomSessionView(
                "1234567", "sid", RoomRole.ADMIN, true, 1, 1, 1, null, null, null, null));
        when(relations.isAdmin("1234567", "20000000")).thenReturn(true, false);
        rooms.lock("1234567").setAccessType("PASSWORD");
        when(rooms.changePassword(any(), any(), any(), any())).thenReturn(1);
        passwordService.removePassword(admin);
        verify(store).invalidateAccess("1234567");
        verify(store, never()).invalidateAdmins(any());
        verify(rooms).changePassword(org.mockito.ArgumentMatchers.eq("1234567"),
                org.mockito.ArgumentMatchers.eq("OPEN"), org.mockito.ArgumentMatchers.isNull(), any());
        assertThrows(BizException.class, () -> passwordService.setPassword(admin, "0123"));
    }

    /** 已解散房间和非正常正式账号都不能沿用 Redis 里的旧会话。 */
    @Test
    void checksActiveRoomAndAccountBeforeRedisVerification() {
        var user = operator("20000000");
        when(store.currentRoomNo("20000000", "login")).thenReturn("1234567");
        when(rooms.active("1234567")).thenReturn(false, true);
        assertEquals(com.voice.common.error.ErrorCode.NOT_FOUND,
                assertThrows(BizException.class, () -> sessions.requireSession(user)).errorCode());
        var banned = new RoomSessionCommand("1234567", "20000000", "login", "sid", "REGULAR", "BANNED");
        assertEquals(com.voice.common.error.ErrorCode.ROOM_PERMISSION_DENIED,
                assertThrows(BizException.class, () -> sessions.requireSession(banned)).errorCode());
        verify(store, never()).verify(any(), any());
    }

    /** 角色变化重读名单即可，不加载数据库行锁。 */
    @Test
    void changedRolesRetryWithoutLock() {
        when(store.admins("1234567")).thenThrow(new BizException(ErrorCode.ROOM_LIST_CHANGED))
                .thenReturn(new RoomMemberListView(0, 1, List.of()));
        admins.admins("1234567");
        verify(rooms, never()).lock(any());
        verify(store, org.mockito.Mockito.times(2)).admins("1234567");
    }

    /** 缓存未就绪最多重试一次，不能无限重放同一操作。 */
    @Test
    void retriesSnapshotOnce() {
        when(store.adminsReady("1234567")).thenReturn(true);
        when(store.admins("1234567")).thenThrow(new BizException(com.voice.common.error.ErrorCode.BUSY));
        assertThrows(BizException.class, () -> admins.admins("1234567"));
        verify(store, org.mockito.Mockito.times(2)).admins("1234567");
    }

    @Test
    void refusesChangedSnapshot() {
        when(store.adminsReady("1234567")).thenReturn(true);
        RoomMemberView row = new RoomMemberView("10000000", null, null, RoomRole.OWNER, true, 1L);
        when(store.members("1234567", 0, 2)).thenReturn(new RoomMemberListView(2, 8, List.of(row, row)));
        String cursor = service.list("1234567", null, 1).nextCursor();
        when(store.members("1234567", 1, 2)).thenReturn(new RoomMemberListView(1, 9, List.of()));
        assertEquals(com.voice.common.error.ErrorCode.ROOM_LIST_CHANGED,
                assertThrows(BizException.class, () -> service.list("1234567", cursor, 1)).errorCode());
    }

    @Test
    void closesOnlyAfterCommit() {
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            lifecycle.close("1234567");
            verify(store, never()).close(any());
            when(rooms.claimClose(org.mockito.ArgumentMatchers.eq("1234567"), any())).thenReturn(1);
            org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                    .forEach(org.springframework.transaction.support.TransactionSynchronization::afterCommit);
            verify(store).close("1234567");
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
        when(store.adminsReady("1234567")).thenReturn(true);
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
        when(accounts.getByUserId("30000000")).thenReturn(target);
        when(store.online("1234567", "30000000")).thenReturn(true);
        when(store.adminsReady("1234567")).thenReturn(true);
        admins.addAdmin(owner, "30000000");
        verify(relations).add("1234567", "30000000", "10000000");
    }

    @Test
    void deniesGuestAndOfflineAccounts() {
        UserAccountDO target = new UserAccountDO();
        target.setStatus("NORMAL");
        target.setAccountType("GUEST");
        when(accounts.getByUserId("30000000")).thenReturn(target);
        assertThrows(BizException.class, () -> admins.addAdmin(operator("10000000"), "30000000"));
        target.setAccountType("REGULAR");
        assertThrows(BizException.class, () -> admins.addAdmin(operator("10000000"), "30000000"));
        verify(relations, never()).add("1234567", "30000000", "10000000");
    }

    @Test
    void removesOfflineAdminWithoutLookingUpAccount() {
        when(relations.isAdmin("1234567", "30000000")).thenReturn(true);
        when(store.adminsReady("1234567")).thenReturn(true);
        admins.removeAdmin(operator("10000000"), "30000000");
        verify(relations).remove("1234567", "30000000");
        verify(store).invalidateAdmins("1234567");
        verify(relations, never()).countAdmins(any());
        verify(store).notifyRole("1234567", "30000000", RoomRole.MEMBER);
        verify(accounts, never()).getByUserId(any());
    }

    @Test
    void duplicateGrantDoesNotBroadcastOrInsert() {
        when(relations.isAdmin("1234567", "30000000")).thenReturn(true);
        when(store.adminsReady("1234567")).thenReturn(true);
        admins.addAdmin(operator("10000000"), "30000000");
        verify(relations, never()).add(any(), any(), any());
        verify(store, never()).notifyRole(any(), any(), any());
    }

    @Test
    void usesDefaultPageAndPreservesRoleOrderAcrossBatchLookup() {
        when(store.adminsReady("1234567")).thenReturn(true);
        RoomMemberView owner = new RoomMemberView("10000000", null, null, RoomRole.OWNER, true, 2L);
        RoomMemberView guest = new RoomMemberView("30000000", null, null, RoomRole.MEMBER, true, 1L);
        // 多取一条，首页偏移 0，条数 21。
        when(store.members("1234567", 0, 21)).thenReturn(new RoomMemberListView(2, 8, List.of(owner, guest)));
        UserAccountDO account = new UserAccountDO();
        account.setUserId("30000000");
        account.setAccountType("GUEST");
        account.setNickname("Nora");
        when(accounts.listByUserIds(List.of("10000000", "30000000"))).thenReturn(List.of(account));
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

    @Test
    void staleRenewalCannotCreateAnotherSession() {
        when(store.currentRoomNo("10000000", "login")).thenReturn("7654321");
        assertThrows(BizException.class, () -> sessions.join(operator("10000000"), null));
        verify(store, never()).join(any(), any(), any(), any(), any(), any());
    }

    @Test
    void rechecksOwnerSessionBeforeCommittingRemoval() {
        RoomSessionCommand owner = operator("10000000");
        when(relations.isAdmin("1234567", "30000000")).thenReturn(true);
        when(store.verify("1234567", owner)).thenThrow(new BizException(com.voice.common.error.ErrorCode.BAD_REQUEST));
        assertThrows(BizException.class, () -> admins.removeAdmin(owner, "30000000"));
        verify(store, never()).notifyRole(any(), any(), any());
        verify(store, never()).invalidateAdmins(any());
    }
}
