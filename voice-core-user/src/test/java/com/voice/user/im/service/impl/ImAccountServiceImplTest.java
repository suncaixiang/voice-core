package com.voice.user.im.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.agora.AgoraChatClient;
import com.voice.infrastructure.agora.AgoraChatProperties;
import com.voice.infrastructure.agora.model.AgoraChatUser;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.im.dao.UserImAccountMapper;
import com.voice.user.im.dataobject.UserImAccountDO;
import com.voice.user.im.enums.ImRegisterStatus;
import com.voice.user.im.model.ImCredential;
import com.voice.user.im.model.ImProfileView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * IM 注册和凭证。Mock 声网客户端，不访问真实密钥。
 *
 * @author scx
 */
class ImAccountServiceImplTest {
    /** 手动推进异步队列，验证提交线程不领取任务。 */
    private final java.util.Queue<Runnable> pending = new java.util.ArrayDeque<>();

    /** 捕获任务，与提交线程分开验证。 */
    @org.junit.jupiter.api.BeforeEach
    void captureTasks() {
        var tasks = org.mockito.Mockito.mock(com.voice.user.manager.CommittedTasks.class);
        when(tasks.registrationCapacity()).thenReturn(100);
        ReflectionTestUtils.setField(service, "blacklist", org.mockito.Mockito.mock(com.voice.user.service.UserBlacklistService.class));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "tasks", tasks);
        org.mockito.Mockito.doAnswer(call -> pending.add(call.getArgument(0)))
                .when(tasks).register(org.mockito.ArgumentMatchers.any());
    }

    private final UserImAccountMapper accounts = mock(UserImAccountMapper.class);
    /** 注册锁与定时任务共享的客户端。 */
    private final org.redisson.api.RedissonClient redis = mock(org.redisson.api.RedissonClient.class);
    private final UserAccountMapper users = mock(UserAccountMapper.class);
    private final AgoraChatClient chat = mock(AgoraChatClient.class);
    private final AgoraChatProperties properties = new AgoraChatProperties();
    /** 实际注册逻辑。 */
    private final ImRegistration registration = new ImRegistration();
    /** 聊天目标校验。 */
    private final ImChatSupport chatSupport = new ImChatSupport();
    private final ImAccountServiceImpl service = new ImAccountServiceImpl();

    @BeforeEach
    void inject() {
        properties.setUserTokenTtl(Duration.ofHours(24));
        var lock = mock(org.redisson.api.RLock.class);
        when(redis.getLock(any(String.class))).thenReturn(lock);
        when(lock.tryLock()).thenReturn(true);
        ReflectionTestUtils.setField(service, "redis", redis);
        var restrictions = new ImBlacklistSync();
        ReflectionTestUtils.setField(restrictions, "accounts", accounts);
        ReflectionTestUtils.setField(restrictions, "blocks", mock(com.voice.user.dao.UserBlacklistMapper.class));
        ReflectionTestUtils.setField(registration, "restrictions", restrictions);
        ReflectionTestUtils.setField(registration, "redis", redis);
        ReflectionTestUtils.setField(registration, "users", users);
        ReflectionTestUtils.setField(registration, "accounts", accounts);
        ReflectionTestUtils.setField(chatSupport, "users", users);
        ReflectionTestUtils.setField(registration, "chat", chat);
        ReflectionTestUtils.setField(service, "accounts", accounts);
        ReflectionTestUtils.setField(service, "users", users);
        ReflectionTestUtils.setField(service, "chat", chat);
        ReflectionTestUtils.setField(service, "properties", properties);
        ReflectionTestUtils.setField(service, "registration", registration);
        ReflectionTestUtils.setField(service, "chatSupport", chatSupport);
        when(chat.ready()).thenReturn(true);
        when(chat.appId()).thenReturn("970ca35de60c44645bbae8a215061b33");
        when(chat.userToken(eq("u37261948"), any())).thenReturn("user-token");
    }

    @Test
    void enqueueInsertsPendingThenRegisters() {
        when(users.getByUserId("37261948")).thenReturn(account(AccountStatus.NORMAL));
        UserImAccountDO row = pending();
        when(accounts.getByUserId("37261948")).thenReturn(null, row);
        when(chat.register("u37261948")).thenReturn(new AgoraChatUser("u9", "uuid-1", true));
        when(accounts.markRegistered(eq(1L), eq("uuid-1"), any())).thenAnswer(invocation -> {
            row.setRegisterStatus(ImRegisterStatus.REGISTERED.name());
            row.setProviderUuid("uuid-1");
            return 1;
        });
        service.enqueue("37261948");
        pending.remove().run();
        verify(accounts).insert(isA(UserImAccountDO.class));
        verify(accounts).markRegistered(eq(1L), eq("uuid-1"), any());
    }

    /** 转正重新启用游客的终止待办，远程注册仍在提交后执行。 */
    @Test
    void upgradeRequeuesSkippedGuest() {
        var skipped = pending();
        skipped.setRegisterStatus(ImRegisterStatus.SKIPPED_GUEST.name());
        when(accounts.getByUserId("37261948")).thenReturn(skipped, pending());
        when(users.getByUserId("37261948")).thenReturn(account(AccountStatus.INCOMPLETE));
        when(chat.register("u37261948")).thenReturn(new AgoraChatUser("u9", "uuid-1", true));
        service.enqueue("37261948");
        verify(accounts).resumeGuestRegistration("37261948");
        verify(chat, never()).register(any());
        pending.remove().run();
        verify(chat).register("u37261948");
    }

    @Test
    void duplicateInsertUsesExistingRow() {
        when(users.getByUserId("37261948")).thenReturn(account(AccountStatus.NORMAL));
        UserImAccountDO existing = registered("uuid-1");
        when(accounts.getByUserId("37261948")).thenReturn(null, existing);
        doThrow(new DuplicateKeyException("dup")).when(accounts).insert(isA(UserImAccountDO.class));
        service.enqueue("37261948");
        pending.remove().run();
        verify(chat, never()).register(any());
        verify(accounts, never()).markRegistered(anyLong(), any(), any());
    }

    @Test
    void registeredRowIsNotOverwritten() {
        when(users.getByUserId("37261948")).thenReturn(account(AccountStatus.NORMAL));
        when(accounts.getByUserId("37261948")).thenReturn(registered("uuid-keep"));
        assertEquals(ImRegisterStatus.REGISTERED.name(), registration.registerRemote("37261948").getRegisterStatus());
        verify(chat, never()).register(any());
        verify(accounts, never()).markRegistered(anyLong(), any(), any());
    }

    @Test
    void remoteUserIsTreatedAsSuccess() {
        when(users.getByUserId("37261948")).thenReturn(account(AccountStatus.NORMAL));
        UserImAccountDO row = pending();
        when(accounts.getByUserId("37261948")).thenReturn(row);
        when(chat.register("u37261948")).thenReturn(new AgoraChatUser("u9", "uuid-2", true));
        when(accounts.markRegistered(eq(1L), eq("uuid-2"), any())).thenAnswer(invocation -> {
            row.setRegisterStatus(ImRegisterStatus.REGISTERED.name());
            row.setProviderUuid("uuid-2");
            return 1;
        });
        assertEquals(ImRegisterStatus.REGISTERED.name(), registration.registerRemote("37261948").getRegisterStatus());
        verify(accounts).markRegistered(eq(1L), eq("uuid-2"), any());
    }

    @Test
    void registerFailureMarksFailed() {
        when(users.getByUserId("37261948")).thenReturn(account(AccountStatus.NORMAL));
        when(accounts.getByUserId("37261948")).thenReturn(pending());
        when(chat.register("u37261948")).thenThrow(new BizException(ErrorCode.IM_UNAVAILABLE));
        assertNull(registration.registerRemote("37261948"));
        verify(accounts).markFailed(1L);
        verify(accounts, never()).markRegistered(anyLong(), any(), any());
    }

    @Test
    void credentialSignsCurrentRegisteredUser() {
        when(accounts.getByUserId("37261948")).thenReturn(registered("uuid-1"));
        ImCredential issued = service.credential(account(AccountStatus.NORMAL));
        assertEquals("970ca35de60c44645bbae8a215061b33", issued.appId());
        assertEquals("u37261948", issued.imUserId());
        assertEquals("user-token", issued.token());
        assertTrue(issued.expireAt() > System.currentTimeMillis());
        verify(chat).userToken("u37261948", Duration.ofHours(24));
        verify(accounts).getByUserId("37261948");
        verifyNoInteractions(redis, users);
        verify(chat, never()).register(any());
    }

    @Test
    void credentialRejectsBanned() {
        BizException ex = assertThrows(BizException.class, () -> service.credential(account(AccountStatus.BANNED)));
        assertEquals(ErrorCode.BANNED, ex.errorCode());
        verify(chat, never()).userToken(any(), any());
    }

    @Test
    void credentialRejectsMissingAccount() {
        BizException ex = assertThrows(BizException.class, () -> service.credential(null));
        assertEquals(ErrorCode.UNAUTHORIZED, ex.errorCode());
    }

    @Test
    void credentialUnavailableWhenChatOff() {
        when(chat.ready()).thenReturn(false);
        BizException ex = assertThrows(BizException.class, () -> service.credential(account(AccountStatus.NORMAL)));
        assertEquals(ErrorCode.IM_UNAVAILABLE, ex.errorCode());
    }

    /** 游客不能通过已有 IM 记录换取凭证，也不能触发双方注册。 */
    @Test
    void guestCannotSignOrStartChat() {
        var guest = account(AccountStatus.NORMAL);
        guest.setAccountType(AccountType.GUEST.name());
        assertEquals(ErrorCode.GUEST_RESTRICTED, assertThrows(BizException.class,
                () -> service.credential(guest)).errorCode());
        assertEquals(ErrorCode.GUEST_RESTRICTED, assertThrows(BizException.class,
                () -> service.chatPermission(guest, "18392047")).errorCode());
        verifyNoInteractions(accounts, users, redis, chat);
    }

    /** 对方是游客时，连发起人也不能提前补注册。 */
    @Test
    void guestTargetStopsBothRegistrations() {
        var guest = peer(AccountStatus.NORMAL);
        guest.setAccountType(AccountType.GUEST.name());
        when(users.getByUserId("18392047")).thenReturn(guest);
        assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, assertThrows(BizException.class,
                () -> service.chatPermission(account(AccountStatus.NORMAL), "18392047")).errorCode());
        verifyNoInteractions(accounts, redis, chat);
    }

    /** 扫描只投递任务，工作线程单条查账号。即使声网尚未就绪也要终止游客补偿。 */
    @Test
    void guestCheckRunsInWorkerForPendingAndFailed() {
        var first = pending();
        var second = pendingPeer();
        second.setRegisterStatus(ImRegisterStatus.FAILED.name());
        var guest = account(AccountStatus.NORMAL);
        guest.setAccountType(AccountType.GUEST.name());
        when(redis.getAtomicLong(any(String.class))).thenReturn(mock(org.redisson.api.RAtomicLong.class));
        when(accounts.listUnregisteredAfter(0L, 100)).thenReturn(List.of(first, second));
        when(accounts.getByUserId(first.getUserId())).thenReturn(first);
        when(accounts.getByUserId(second.getUserId())).thenReturn(second);
        when(users.getByUserId(any())).thenReturn(guest);
        when(chat.ready()).thenReturn(false);
        assertEquals(2, service.flushPending());
        verifyNoInteractions(users);
        pending.remove().run();
        verify(users).getByUserId(first.getUserId());
        verify(users, never()).getByUserId(second.getUserId());
        verify(accounts).markGuestSkipped(first.getId());
        pending.remove().run();
        verify(users).getByUserId(second.getUserId());
        verify(accounts).markGuestSkipped(second.getId());
        verify(chat, never()).register(any());
    }

    /** 已删除或已终止的记录不能被迟到的补偿重新创建或注册。 */
    @Test
    void staleTasksDoNotReviveMissingOrFinishedRows() {
        var skipped = pending();
        skipped.setRegisterStatus(ImRegisterStatus.SKIPPED_GUEST.name());
        when(accounts.getByUserId("37261948")).thenReturn(null, registered("ok"), skipped);
        registration.processPending("37261948");
        registration.processPending("37261948");
        registration.processPending("37261948");
        assertThrows(BizException.class, () -> service.credential(account(AccountStatus.NORMAL)));
        verify(accounts, never()).insert(isA(UserImAccountDO.class));
        verifyNoInteractions(users);
        verify(chat, never()).register(any());
        verify(chat, never()).userToken(any(), any());
    }

    /** 只有确认是正式账号才尝试远程注册，缺失和未知类型均不误标游客。 */
    @Test
    void retryNeedsKnownRegularAccount() {
        var unknown = account(AccountStatus.NORMAL);
        unknown.setAccountType(null);
        when(accounts.getByUserId("37261948")).thenReturn(pending());
        when(users.getByUserId("37261948")).thenReturn(null, unknown, account(AccountStatus.NORMAL));
        registration.processPending("37261948");
        registration.processPending("37261948");
        verifyNoInteractions(chat);
        when(chat.register("u37261948")).thenReturn(new AgoraChatUser("u37261948", "uuid", true));
        registration.processPending("37261948");
        verify(accounts).markRegistered(eq(1L), eq("uuid"), any());
        verify(accounts, never()).markGuestSkipped(anyLong());
    }

    /** 资料查询允许混合用户号，游客同样展示，且不访问声网或注册表。 */
    @Test
    void profilesReturnGuestsAndRegularAccounts() {
        var guest = peer(AccountStatus.NORMAL);
        guest.setAccountType(AccountType.GUEST.name());
        var ids = List.of("37261948", guest.getUserId());
        when(users.listByUserIds(ids)).thenReturn(List.of(account(AccountStatus.NORMAL), guest));
        assertEquals(List.of("u37261948", "u18392047"), service.profiles(ids).stream().map(ImProfileView::imUserId).toList());
        verifyNoInteractions(accounts, redis, chat);
    }

    @Test
    void profilesSkipCancelledAndKeepStableImUserId() {
        UserAccountDO live = new UserAccountDO();
        live.setId(9L);
        live.setUserId("37261948");
        live.setNickname("Nora");
        live.setAvatarKey("a.png");
        live.setStatus(AccountStatus.NORMAL.name());
        UserAccountDO gone = new UserAccountDO();
        gone.setId(8L);
        gone.setUserId("18392047");
        gone.setStatus(AccountStatus.CANCELLED.name());
        when(users.listByUserIds(List.of("37261948", "18392047"))).thenReturn(List.of(live, gone));
        List<ImProfileView> views = service.profiles(List.of("37261948", "18392047"));
        assertEquals(1, views.size());
        assertEquals("u37261948", views.getFirst().imUserId());
        assertEquals("37261948", views.getFirst().userId());
        verify(chat, never()).register(any());
    }

    @Test
    void disconnectFailureIsSwallowed() {
        when(accounts.getByUserId("37261948")).thenReturn(registered("uuid-1"));
        doThrow(new BizException(ErrorCode.IM_UNAVAILABLE)).when(chat).disconnect("u37261948");
        service.disconnectQuietly("37261948");
        verify(chat).disconnect("u37261948");
    }

    @Test
    void removeDeletesRemoteAndLocal() {
        var row = registered("uuid-1");
        row.setRegisterStatus(ImRegisterStatus.DELETE_PENDING.name());
        when(accounts.getByUserId("37261948")).thenReturn(row);
        service.removeQuietly("37261948");
        verify(chat).disconnect("u37261948");
        verify(chat).delete("u37261948");
        verify(accounts).deleteById(1L);
    }

    /** 远端失败先保留待办，定时扫描只重试删除。 */
    @Test
    void failedDeletionIsRetriedWithoutRegistration() {
        var row = pending();
        row.setRegisterStatus(ImRegisterStatus.DELETE_PENDING.name());
        when(accounts.getByUserId("37261948")).thenReturn(row);
        doThrow(new BizException(ErrorCode.IM_UNAVAILABLE)).doNothing().when(chat).delete("u37261948");
        service.removeQuietly("37261948");
        verify(accounts, never()).deleteById(1L);
        registration.processPending("37261948");
        verify(accounts).deleteById(1L);
        verify(chat, never()).register(any());
    }

    /** 注销后迟到的注册和历史补偿不能重新创建 IM。 */
    @Test
    void cancelledAccountNeverRegisters() {
        when(users.getByUserId("37261948")).thenReturn(account(AccountStatus.CANCELLED));
        when(accounts.getByUserId("37261948")).thenReturn(pending());
        assertNull(registration.registerRemote("37261948"));
        registration.processPending("37261948");
        verify(accounts).scheduleDeletion("37261948", "u37261948");
        verify(accounts, never()).insert(isA(UserImAccountDO.class));
        verify(chat, never()).register(any());
        verify(chat).delete("u37261948");
    }

    @Test
    void deactivateIsReserved() {
        when(accounts.getByUserId("37261948")).thenReturn(registered("uuid-1"));
        service.deactivateQuietly("37261948");
        verify(chat).deactivate("u37261948");
    }

    @Test
    void chatPermissionAllowsWhenBothRegistered() {
        when(users.getByUserId("18392047")).thenReturn(peer(AccountStatus.NORMAL));
        when(accounts.getByUserId("37261948")).thenReturn(registered("uuid-1"));
        when(accounts.getByUserId("18392047")).thenReturn(registeredPeer("uuid-2"));
        service.chatPermission(account(AccountStatus.NORMAL), "18392047");
        verify(chat, never()).register(any());
    }

    @Test
    void chatPermissionRejectsIncompleteActor() {
        BizException ex = assertThrows(BizException.class,
                () -> service.chatPermission(account(AccountStatus.INCOMPLETE), "18392047"));
        assertEquals(ErrorCode.PROFILE_INCOMPLETE, ex.errorCode());
        verify(users, never()).getByUserId(any());
        verify(chat, never()).register(any());
    }

    @Test
    void chatPermissionRejectsIncompletePeer() {
        when(users.getByUserId("18392047")).thenReturn(peer(AccountStatus.INCOMPLETE));
        BizException ex = assertThrows(BizException.class,
                () -> service.chatPermission(account(AccountStatus.NORMAL), "18392047"));
        assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, ex.errorCode());
        verify(chat, never()).register(any());
    }

    @Test
    void chatPermissionRejectsSelf() {
        BizException ex = assertThrows(BizException.class,
                () -> service.chatPermission(account(AccountStatus.NORMAL), "37261948"));
        assertEquals(ErrorCode.BAD_REQUEST, ex.errorCode());
        verify(chat, never()).register(any());
    }

    @Test
    void chatPermissionRejectsBlankAndInvalidId() {
        UserAccountDO me = account(AccountStatus.NORMAL);
        assertEquals(ErrorCode.BAD_REQUEST,
                assertThrows(BizException.class, () -> service.chatPermission(me, null)).errorCode());
        assertEquals(ErrorCode.BAD_REQUEST,
                assertThrows(BizException.class, () -> service.chatPermission(me, "  ")).errorCode());
        assertEquals(ErrorCode.BAD_REQUEST,
                assertThrows(BizException.class, () -> service.chatPermission(me, "10002")).errorCode());
        verify(users, never()).getByUserId(any());
    }

    @Test
    void chatPermissionRejectsCancelledPeer() {
        when(users.getByUserId("18392047")).thenReturn(peer(AccountStatus.CANCELLED));
        BizException ex = assertThrows(BizException.class,
                () -> service.chatPermission(account(AccountStatus.NORMAL), "18392047"));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
        verify(chat, never()).register(any());
    }

    @Test
    void chatPermissionRejectsMissingPeer() {
        when(users.getByUserId("18392047")).thenReturn(null);
        BizException ex = assertThrows(BizException.class,
                () -> service.chatPermission(account(AccountStatus.NORMAL), "18392047"));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
    }

    @Test
    void chatPermissionRejectsBannedActor() {
        BizException ex = assertThrows(BizException.class,
                () -> service.chatPermission(account(AccountStatus.BANNED), "18392047"));
        assertEquals(ErrorCode.BANNED, ex.errorCode());
        verify(users, never()).getByUserId(any());
    }

    @Test
    void chatPermissionRejectsBannedPeer() {
        when(users.getByUserId("18392047")).thenReturn(peer(AccountStatus.BANNED));
        BizException ex = assertThrows(BizException.class,
                () -> service.chatPermission(account(AccountStatus.NORMAL), "18392047"));
        assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, ex.errorCode());
        verify(chat, never()).register(any());
    }

    @Test
    void chatPermissionRegistersMissingPeer() {
        UserImAccountDO pendingPeer = pendingPeer();
        when(users.getByUserId("18392047")).thenReturn(peer(AccountStatus.NORMAL));
        when(accounts.getByUserId("37261948")).thenReturn(registered("uuid-1"));
        when(accounts.getByUserId("18392047")).thenReturn(pendingPeer);
        when(chat.register("u18392047")).thenReturn(new AgoraChatUser("u18392047", "uuid-2", true));
        when(accounts.markRegistered(eq(2L), eq("uuid-2"), any())).thenAnswer(invocation -> {
            pendingPeer.setRegisterStatus(ImRegisterStatus.REGISTERED.name());
            pendingPeer.setProviderUuid("uuid-2");
            return 1;
        });
        service.chatPermission(account(AccountStatus.NORMAL), "18392047");
        verify(chat).register("u18392047");
        verify(accounts).markRegistered(eq(2L), eq("uuid-2"), any());
    }

    @Test
    void chatPermissionUnavailableWhenPeerRegisterFails() {
        when(users.getByUserId("18392047")).thenReturn(peer(AccountStatus.NORMAL));
        when(accounts.getByUserId("37261948")).thenReturn(registered("uuid-1"));
        when(accounts.getByUserId("18392047")).thenReturn(pendingPeer());
        when(chat.register("u18392047")).thenThrow(new BizException(ErrorCode.IM_UNAVAILABLE));
        BizException ex = assertThrows(BizException.class,
                () -> service.chatPermission(account(AccountStatus.NORMAL), "18392047"));
        assertEquals(ErrorCode.IM_UNAVAILABLE, ex.errorCode());
        verify(accounts).markFailed(2L);
    }

    @Test
    void chatPermissionUnavailableWhenChatOff() {
        when(chat.ready()).thenReturn(false);
        when(users.getByUserId("18392047")).thenReturn(peer(AccountStatus.NORMAL));
        BizException ex = assertThrows(BizException.class,
                () -> service.chatPermission(account(AccountStatus.NORMAL), "18392047"));
        assertEquals(ErrorCode.IM_UNAVAILABLE, ex.errorCode());
        verify(chat, never()).register(any());
    }

    private static UserAccountDO account(AccountStatus status) {
        UserAccountDO account = new UserAccountDO();
        account.setId(9L);
        account.setUserId("37261948");
        account.setAccountType(AccountType.REGULAR.name());
        account.setStatus(status.name());
        return account;
    }

    private static UserImAccountDO pending() {
        UserImAccountDO row = new UserImAccountDO();
        row.setId(1L);
        row.setUserId("37261948");
        row.setImUserId("u37261948");
        row.setRegisterStatus(ImRegisterStatus.PENDING.name());
        return row;
    }

    private static UserImAccountDO registered(String uuid) {
        UserImAccountDO row = pending();
        row.setRegisterStatus(ImRegisterStatus.REGISTERED.name());
        row.setProviderUuid(uuid);
        return row;
    }

    private static UserAccountDO peer(AccountStatus status) {
        UserAccountDO account = new UserAccountDO();
        account.setId(8L);
        account.setUserId("18392047");
        account.setNickname("Sam");
        account.setAvatarKey("b.png");
        account.setAccountType(AccountType.REGULAR.name());
        account.setStatus(status.name());
        return account;
    }

    private static UserImAccountDO pendingPeer() {
        UserImAccountDO row = new UserImAccountDO();
        row.setId(2L);
        row.setUserId("18392047");
        row.setImUserId("u18392047");
        row.setRegisterStatus(ImRegisterStatus.PENDING.name());
        return row;
    }

    private static UserImAccountDO registeredPeer(String uuid) {
        UserImAccountDO row = pendingPeer();
        row.setRegisterStatus(ImRegisterStatus.REGISTERED.name());
        row.setProviderUuid(uuid);
        return row;
    }
}
