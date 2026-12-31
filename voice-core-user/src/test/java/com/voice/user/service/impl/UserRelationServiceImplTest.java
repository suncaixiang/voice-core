package com.voice.user.service.impl;

import com.voice.user.model.RelationLimits;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserFollowMapper;
import com.voice.user.dao.UserFollowRecordMapper;
import com.voice.user.dao.UserFriendMapper;
import com.voice.user.dao.UserStatisticsMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserFollowRecordDO;
import com.voice.user.dataobject.UserStatisticsDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.FollowRecordType;
import com.voice.user.enums.OutboxFrameType;
import com.voice.user.enums.RedDotType;
import com.voice.user.model.RedDotSnapshot;
import com.voice.user.service.BizOutboxPublisher;
import com.voice.user.service.RedDotService;
import com.voice.user.service.UserRelationLimitService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 关系变更的并发控制、幂等、限额及副作用。
 *
 * @author scx
 */
class UserRelationServiceImplTest {
    private final UserFollowMapper follows = mock(UserFollowMapper.class);
    /** 验证互关的两个方向仅在实际变更时同步一次。 */
    private final UserFriendMapper friends = mock(UserFriendMapper.class);
    private final UserFollowRecordMapper records = mock(UserFollowRecordMapper.class);
    private final UserStatisticsMapper statistics = mock(UserStatisticsMapper.class);
    private final UserAccountMapper accounts = mock(UserAccountMapper.class);
    private final UserRelationLimitService provider = mock(UserRelationLimitService.class);
    /** 同一操作只准读取一次的上限。 */
    private final RelationLimits limits = mock(RelationLimits.class);
    private final RedDotService redDots = mock(RedDotService.class);
    private final BizOutboxPublisher outbox = mock(BizOutboxPublisher.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final UserRelationServiceImpl relations = new UserRelationServiceImpl();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(relations, "blacklist", org.mockito.Mockito.mock(com.voice.user.service.UserBlacklistService.class));
        ReflectionTestUtils.setField(relations, "follows", follows);
        var stats = new RelationStatsSupport(statistics, follows, friends);
        ReflectionTestUtils.setField(relations, "stats", stats);
        ReflectionTestUtils.setField(relations, "redDots", redDots);
        ReflectionTestUtils.setField(relations, "writer",
                new RelationWriter(follows, new FriendshipWriter(friends), records, stats, provider, redDots, outbox, new ObjectMapper()));
        ReflectionTestUtils.setField(relations, "accounts", accounts);
        when(provider.forFollow()).thenReturn(limits);
        ReflectionTestUtils.setField(relations, "lists", new RelationListSupport());
        ReflectionTestUtils.setField(relations, "transactionManager", transactions);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());

        stubAccount(1L, "11111111", AccountStatus.NORMAL);
        stubAccount(2L, "22222222", AccountStatus.NORMAL);
        when(statistics.getByUserId(anyString()))
                .thenAnswer(invocation -> counts(invocation.getArgument(0), 0, 0L, 0));
        when(statistics.replaceCounts(anyString(), anyInt(), anyLong(), anyInt(), any())).thenReturn(1);
        when(follows.insertEdge(anyString(), anyString(), any())).thenReturn(1);
        when(friends.insertPair(anyString(), anyString())).thenReturn(2);
        when(friends.deletePair(anyString(), anyString())).thenReturn(2);
        when(redDots.markUnread(anyString(), any())).thenAnswer(invocation ->
                RedDotSnapshot.of(invocation.getArgument(1), 1L, 0L));
    }

    /** 两个方向均在写入前拒绝，不能建立互关或产生任何统计与通知。 */
    @Test
    void guestCannotFollowOrBeFollowed() {
        var guest = account(1L, "11111111", AccountStatus.NORMAL);
        guest.setAccountType(AccountType.GUEST.name());
        when(accounts.getByUserId("11111111")).thenReturn(guest);
        assertEquals(ErrorCode.GUEST_RESTRICTED, assertThrows(BizException.class,
                () -> relations.follow("11111111", "22222222")).errorCode());
        assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, assertThrows(BizException.class,
                () -> relations.follow("22222222", "11111111")).errorCode());
        verify(accounts, never()).lockRelationAccount(any());
        verifyNoInteractions(follows, records, statistics, redDots, outbox);
    }

    /** 锁内取到游客时不沿用加锁之前的资格。 */
    @Test
    void recheckGuestTypeOnBothLockedAccounts() {
        var guest = account(1L, "11111111", AccountStatus.NORMAL);
        guest.setAccountType(AccountType.GUEST.name());
        when(accounts.lockRelationAccount("11111111")).thenReturn(guest);
        assertEquals(ErrorCode.GUEST_RESTRICTED, assertThrows(BizException.class,
                () -> relations.follow("11111111", "22222222")).errorCode());
        assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, assertThrows(BizException.class,
                () -> relations.follow("22222222", "11111111")).errorCode());
        verifyNoInteractions(follows, records, statistics, redDots, outbox);
    }

    @Test
    void followIsIdempotentAndDoesNotNotifyAgain() {
        when(follows.countPair("11111111", "22222222")).thenReturn(1);

        relations.follow("11111111", "22222222");

        verify(follows, never()).insertEdge(anyString(), anyString(), any());
        verifyNoInteractions(provider, limits, records, statistics, redDots, outbox);
    }

    @Test
    void followLocksInAccountIdOrderBeforeCheckingRelationsAndLimits() {
        relations.follow("22222222", "11111111");

        InOrder order = inOrder(accounts, follows, limits);
        order.verify(accounts).lockRelationAccount("11111111");
        order.verify(accounts).lockRelationAccount("22222222");
        order.verify(follows).countPair("22222222", "11111111");
        order.verify(follows).countPair("11111111", "22222222");
        order.verify(limits).assertFollowing(0);
        order.verify(follows).insertEdge(eq("22222222"), eq("11111111"), any());
    }

    @Test
    void followStrangerWritesCountsAndRedDots() {
        when(statistics.getByUserId("11111111")).thenReturn(counts("11111111", 3, 5L, 2));
        when(statistics.getByUserId("22222222")).thenReturn(counts("22222222", 9, 11L, 4));

        relations.follow("11111111", "22222222");

        verify(records).insertRecord(argThat(row -> record(row, "11111111", "22222222", FollowRecordType.FOLLOW)));
        verify(statistics).replaceCounts(eq("11111111"), eq(4), eq(5L), eq(2), any());
        verify(statistics).replaceCounts(eq("22222222"), eq(9), eq(12L), eq(4), any());
        verify(redDots).markUnread("11111111", RedDotType.FOLLOWING);
        verify(redDots).markUnread("22222222", RedDotType.FOLLOWER);
        verify(redDots, never()).markUnread(anyString(), eq(RedDotType.FRIEND));
        verify(outbox).enqueueBatch(eq("11111111"), argThat(frames ->
                frames.size() == 2 && frames.getLast().type() == OutboxFrameType.USER_RELATION_CHANGED));
        verify(outbox).enqueueBatch(eq("22222222"), argThat(frames ->
                frames.size() == 3 && frames.getLast().type() == OutboxFrameType.USER_FOLLOWED));
    }

    @Test
    void followRecoversMissingStatisticsBeforeCheckingLimits() {
        when(statistics.getByUserId("11111111")).thenReturn(null);
        when(follows.countFollowing("11111111")).thenReturn(3);
        when(follows.countFollower("11111111")).thenReturn(9L);
        when(friends.countByUserId("11111111")).thenReturn(1);

        relations.follow("11111111", "22222222");

        InOrder order = inOrder(follows, limits, statistics);
        order.verify(follows).countFollowing("11111111");
        order.verify(limits).assertFollowing(3);
        order.verify(follows).insertEdge(eq("11111111"), eq("22222222"), any());
        order.verify(statistics).replaceCounts(eq("11111111"), eq(4), eq(9L), eq(1), any());
    }

    @Test
    void mutualFollowBecomesFriend() {
        when(follows.countPair("22222222", "11111111")).thenReturn(1);
        when(statistics.getByUserId("11111111")).thenReturn(counts("11111111", 1, 4L, 1));
        when(statistics.getByUserId("22222222")).thenReturn(counts("22222222", 5, 7L, 2));

        relations.follow("11111111", "22222222");

        verify(provider).forFollow();
        verify(limits).assertFriend(1);
        verify(limits).assertTargetFriend(2);
        verify(friends).insertPair("11111111", "22222222");
        verify(records).insertRecord(argThat(row -> record(row, "11111111", "22222222", FollowRecordType.FOLLOW)));
        verify(statistics).replaceCounts(eq("11111111"), eq(2), eq(4L), eq(2), any());
        verify(statistics).replaceCounts(eq("22222222"), eq(5), eq(8L), eq(3), any());
        verify(redDots).markUnread("11111111", RedDotType.FRIEND);
        verify(redDots).markUnread("22222222", RedDotType.FRIEND);
        verify(outbox).enqueueBatch(eq("11111111"), argThat(frames ->
                frames.getLast().type() == OutboxFrameType.USER_RELATION_CHANGED));
    }

    @Test
    void reachingTargetFriendLimitProducesNoWrite() {
        when(follows.countPair("22222222", "11111111")).thenReturn(1);
        doThrow(new BizException(ErrorCode.TARGET_FRIEND_LIMIT_REACHED)).when(limits).assertTargetFriend(anyInt());

        BizException failure = assertThrows(BizException.class, () -> relations.follow("11111111", "22222222"));

        assertEquals(ErrorCode.TARGET_FRIEND_LIMIT_REACHED, failure.errorCode());
        verifyNoInteractions(friends);
        verify(follows, never()).insertEdge(anyString(), anyString(), any());
        verify(statistics, never()).replaceCounts(anyString(), anyInt(), anyLong(), anyInt(), any());
        verifyNoInteractions(records, redDots, outbox);
    }

    @Test
    void fullFriendsCanStillFollowStranger() {
        doThrow(new BizException(ErrorCode.FRIEND_LIMIT_REACHED)).when(limits).assertFriend(anyInt());
        doThrow(new BizException(ErrorCode.TARGET_FRIEND_LIMIT_REACHED)).when(limits).assertTargetFriend(anyInt());

        relations.follow("11111111", "22222222");

        verify(limits, never()).assertFriend(anyInt());
        verify(limits, never()).assertTargetFriend(anyInt());
    }

    @Test
    void unfollowRemovesFriendAndDoesNotNotify() {
        when(follows.countPair("11111111", "22222222")).thenReturn(1);
        when(follows.countPair("22222222", "11111111")).thenReturn(1);
        when(follows.deleteByPair("11111111", "22222222")).thenReturn(1);
        when(statistics.getByUserId("11111111")).thenReturn(counts("11111111", 6, 7L, 2));
        when(statistics.getByUserId("22222222")).thenReturn(counts("22222222", 7, 9L, 2));

        relations.unfollow("11111111", "22222222");

        verify(records).insertRecord(argThat(row -> record(row, "11111111", "22222222", FollowRecordType.UNFOLLOW)));
        verify(statistics).replaceCounts(eq("11111111"), eq(5), eq(7L), eq(1), any());
        verify(statistics).replaceCounts(eq("22222222"), eq(7), eq(8L), eq(1), any());
        verifyNoInteractions(provider, limits, redDots, outbox);
    }

    @Test
    void unfollowIsIdempotentAndDoesNotChangeCounts() {
        relations.unfollow("11111111", "22222222");

        verify(follows, never()).deleteByPair(anyString(), anyString());
        verifyNoInteractions(provider, limits, records, statistics, redDots, outbox);
    }

    @Test
    void removeFollowerDeletesFanEdgeAndDoesNotNotify() {
        when(follows.countPair("22222222", "11111111")).thenReturn(1);
        when(follows.countPair("11111111", "22222222")).thenReturn(1);
        when(follows.deleteByPair("22222222", "11111111")).thenReturn(1);
        when(statistics.getByUserId("22222222")).thenReturn(counts("22222222", 6, 7L, 2));
        when(statistics.getByUserId("11111111")).thenReturn(counts("11111111", 7, 9L, 2));

        relations.removeFollower("11111111", "22222222");

        verify(records).insertRecord(argThat(row -> record(row, "22222222", "11111111", FollowRecordType.UNFOLLOW)));
        verify(statistics).replaceCounts(eq("22222222"), eq(5), eq(7L), eq(1), any());
        verify(statistics).replaceCounts(eq("11111111"), eq(7), eq(8L), eq(1), any());
        verifyNoInteractions(provider, limits, redDots, outbox);
    }

    @Test
    void removeFollowerIsIdempotentAndDoesNotChangeCounts() {
        relations.removeFollower("11111111", "22222222");

        verify(follows, never()).deleteByPair(anyString(), anyString());
        verifyNoInteractions(provider, limits, records, statistics, redDots, outbox);
    }

    @Test
    void canRemoveCancelledFollower() {
        stubAccount(2L, "22222222", AccountStatus.CANCELLED);
        when(follows.countPair("22222222", "11111111")).thenReturn(1);
        when(follows.countFollowing("22222222")).thenReturn(2);
        when(follows.countFollower("11111111")).thenReturn(3L);
        when(follows.deleteByPair("22222222", "11111111")).thenReturn(1);

        relations.removeFollower("11111111", "22222222");

        verify(follows).deleteByPair("22222222", "11111111");
        verify(records).insertRecord(argThat(row -> record(row, "22222222", "11111111", FollowRecordType.UNFOLLOW)));
        verifyNoInteractions(redDots, outbox);
    }

    @Test
    void cannotRemoveSelfAsFollower() {
        BizException self = assertThrows(BizException.class, () -> relations.removeFollower("11111111", "11111111"));
        assertEquals(ErrorCode.CANNOT_FOLLOW_SELF, self.errorCode());
        verify(accounts, never()).getByUserId(anyString());
        verifyNoInteractions(follows, records, statistics, redDots, outbox);
    }

    @Test
    void canUnfollowCancelledAccountAndRecoverStaleZeroCounts() {
        stubAccount(2L, "22222222", AccountStatus.CANCELLED);
        when(follows.countPair("11111111", "22222222")).thenReturn(1);
        when(follows.countFollowing("11111111")).thenReturn(2);
        when(follows.countFollower("22222222")).thenReturn(3L);
        when(follows.deleteByPair("11111111", "22222222")).thenReturn(1);

        relations.unfollow("11111111", "22222222");

        InOrder order = inOrder(follows, statistics);
        order.verify(follows).countFollowing("11111111");
        order.verify(follows).countFollower("22222222");
        order.verify(follows).deleteByPair("11111111", "22222222");
        order.verify(statistics).replaceCounts(eq("11111111"), eq(1), eq(0L), eq(0), any());
        order.verify(statistics).replaceCounts(eq("22222222"), eq(0), eq(2L), eq(0), any());
    }

    @Test
    void concurrentLockFailureRetriesInFreshTransaction() {
        SimpleTransactionStatus failed = new SimpleTransactionStatus();
        SimpleTransactionStatus succeeded = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenReturn(failed, succeeded);
        when(accounts.lockRelationAccount("11111111"))
                .thenThrow(new PessimisticLockingFailureException("lock failure"))
                .thenReturn(account(1L, "11111111", AccountStatus.NORMAL));

        relations.follow("11111111", "22222222");

        InOrder order = inOrder(transactions, accounts, follows);
        order.verify(transactions).getTransaction(argThat(UserRelationServiceImplTest::freshReadCommitted));
        order.verify(accounts).lockRelationAccount("11111111");
        order.verify(transactions).commit(failed);
        assertTrue(failed.isRollbackOnly());
        order.verify(transactions).getTransaction(argThat(UserRelationServiceImplTest::freshReadCommitted));
        order.verify(accounts).lockRelationAccount("11111111");
        order.verify(follows).insertEdge(eq("11111111"), eq("22222222"), any());
        order.verify(transactions).commit(succeeded);
        verify(records).insertRecord(any());
    }

    @Test
    void persistentLockFailureReturnsBusyAfterThreeAttempts() {
        when(accounts.lockRelationAccount("11111111")).thenThrow(new PessimisticLockingFailureException("lock failure"));

        BizException failure = assertThrows(BizException.class, () -> relations.follow("11111111", "22222222"));

        assertEquals(ErrorCode.BUSY, failure.errorCode());
        verify(transactions, times(3)).getTransaction(argThat(UserRelationServiceImplTest::freshReadCommitted));
        verifyNoInteractions(follows, statistics, records, redDots, outbox);
    }

    @Test
    void followRevalidatesTargetStatusAfterLocking() {
        when(accounts.lockRelationAccount("22222222")).thenReturn(account(2L, "22222222", AccountStatus.CANCELLED));

        BizException failure = assertThrows(BizException.class, () -> relations.follow("11111111", "22222222"));

        assertEquals(ErrorCode.NOT_FOUND, failure.errorCode());
        verifyNoInteractions(follows, statistics, records, redDots, outbox);
    }

    @Test
    void cannotFollowSelfOrBanned() {
        BizException self = assertThrows(BizException.class, () -> relations.follow("11111111", "11111111"));
        assertEquals(ErrorCode.CANNOT_FOLLOW_SELF, self.errorCode());
        verify(accounts, never()).getByUserId(anyString());
        stubAccount(2L, "22222222", AccountStatus.BANNED);
        BizException banned = assertThrows(BizException.class, () -> relations.follow("11111111", "22222222"));
        assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, banned.errorCode());
        BizException missing = assertThrows(BizException.class, () -> relations.follow("11111111", "33333333"));
        assertEquals(ErrorCode.NOT_FOUND, missing.errorCode());
    }

    @Test
    void onlyNormalAccountsCanFollow() {
        stubAccount(1L, "11111111", AccountStatus.INCOMPLETE);
        BizException actorIncomplete = assertThrows(BizException.class, () -> relations.follow("11111111", "22222222"));
        assertEquals(ErrorCode.PROFILE_INCOMPLETE, actorIncomplete.errorCode());
        stubAccount(1L, "11111111", AccountStatus.BANNED);
        BizException actorBanned = assertThrows(BizException.class, () -> relations.follow("11111111", "22222222"));
        assertEquals(ErrorCode.BANNED, actorBanned.errorCode());
        stubAccount(1L, "11111111", AccountStatus.NORMAL);
        stubAccount(2L, "22222222", AccountStatus.INCOMPLETE);
        BizException targetIncomplete = assertThrows(BizException.class, () -> relations.follow("11111111", "22222222"));
        assertEquals(ErrorCode.TARGET_USER_UNAVAILABLE, targetIncomplete.errorCode());
        verify(follows, never()).insertEdge(anyString(), anyString(), any());
        verifyNoInteractions(records);
    }

    @Test
    void recalculateLocksAccountBeforeRewritingCountsWithoutNotifying() {
        stubAccount(8L, "88888888", AccountStatus.NORMAL);
        when(follows.countFollowing("88888888")).thenReturn(3);
        when(follows.countFollower("88888888")).thenReturn(9L);
        when(friends.countByUserId("88888888")).thenReturn(1);

        relations.recalculate("88888888");

        InOrder order = inOrder(accounts, follows, statistics);
        order.verify(accounts).lockRelationAccount("88888888");
        order.verify(follows).countFollowing("88888888");
        order.verify(statistics).replaceCounts(eq("88888888"), eq(3), eq(9L), eq(1), any());
        verifyNoInteractions(records, redDots, outbox);
    }

    @Test
    void recalculateBatchIncludesAccountsWithoutStatistics() {
        when(accounts.listIdsAfter(0L, 200)).thenReturn(List.of(1L, 2L));
        when(accounts.selectById(1L)).thenReturn(account(1L, "11111111", AccountStatus.NORMAL));
        when(accounts.selectById(2L)).thenReturn(account(2L, "22222222", AccountStatus.NORMAL));
        when(statistics.getByUserId("22222222")).thenReturn(null);
        when(follows.countFollower("22222222")).thenReturn(3L);

        assertEquals(2L, relations.recalculateBatch(0L, 250));

        verify(statistics).replaceCounts(eq("22222222"), eq(0), eq(3L), eq(0), any());
        verifyNoInteractions(records, redDots, outbox);
    }

    private void stubAccount(long id, String userId, AccountStatus status) {
        UserAccountDO row = account(id, userId, status);
        when(accounts.getByUserId(userId)).thenReturn(row);
        when(accounts.lockRelationAccount(userId)).thenReturn(row);
    }

    private static boolean record(UserFollowRecordDO row, String followerId, String followingId, FollowRecordType type) {
        return followerId.equals(row.getFollowerId())
                && followingId.equals(row.getFollowingId())
                && type.matches(row.getRecordType());
    }

    private static UserAccountDO account(long id, String userId, AccountStatus status) {
        UserAccountDO account = new UserAccountDO();
        account.setId(id);
        account.setUserId(userId);
        account.setAccountType(AccountType.REGULAR.name());
        account.setStatus(status.name());
        return account;
    }

    private static UserStatisticsDO counts(String userId, int followingCount, long followerCount, int friendCount) {
        UserStatisticsDO row = new UserStatisticsDO();
        row.setUserId(userId);
        row.setFollowingCount(followingCount);
        row.setFollowerCount(followerCount);
        row.setFriendCount(friendCount);
        return row;
    }

    private static boolean freshReadCommitted(TransactionDefinition definition) {
        return definition.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW
                && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_READ_COMMITTED;
    }

    /** 操作者主键较大时，锁顺序不能改变边的方向。覆盖四种初始关系及三个动作。 */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "FOLLOW,0,0,1,0", "FOLLOW,1,0,1,0", "FOLLOW,0,1,1,1", "FOLLOW,1,1,1,1",
            "UNFOLLOW,0,0,0,0", "UNFOLLOW,1,0,0,0", "UNFOLLOW,0,1,0,1", "UNFOLLOW,1,1,0,1",
            "REMOVE,0,0,0,0", "REMOVE,1,0,1,0", "REMOVE,0,1,0,0", "REMOVE,1,1,1,0"
    })
    void relationDirections(String action, int outgoing, int incoming, int nextOut, int nextIn) {
        String actor = "22222222";
        String target = "11111111";
        when(follows.countPair(actor, target)).thenReturn(outgoing);
        when(follows.countPair(target, actor)).thenReturn(incoming);
        when(follows.deleteByPair(anyString(), anyString())).thenReturn(1);
        when(statistics.getByUserId(actor)).thenReturn(counts(actor, outgoing, incoming, outgoing * incoming));
        when(statistics.getByUserId(target)).thenReturn(counts(target, incoming, outgoing, outgoing * incoming));
        switch (action) {
            case "FOLLOW" -> relations.follow(actor, target);
            case "UNFOLLOW" -> relations.unfollow(actor, target);
            case "REMOVE" -> relations.removeFollower(actor, target);
            default -> throw new AssertionError(action);
        }
        if (outgoing == nextOut && incoming == nextIn) {
            verifyNoInteractions(friends);
            verify(follows, never()).insertEdge(anyString(), anyString(), any());
            verify(follows, never()).deleteByPair(anyString(), anyString());
            verifyNoInteractions(records, statistics, redDots, outbox);
            return;
        }
        int friendCount = nextOut * nextIn;
        // 只在跨越互关边界时修改好友表，单向变更和重复请求没有好友副作用。
        if (friendCount > outgoing * incoming) {
            verify(friends).insertPair(actor, target);
        } else if (friendCount < outgoing * incoming) {
            verify(friends).deletePair(nextOut < outgoing ? actor : target, nextOut < outgoing ? target : actor);
        } else {
            verifyNoInteractions(friends);
        }
        verify(statistics).replaceCounts(eq(actor), eq(nextOut), eq((long) nextIn), eq(friendCount), any());
        verify(statistics).replaceCounts(eq(target), eq(nextIn), eq((long) nextOut), eq(friendCount), any());
        if (nextOut > outgoing) {
            verify(follows).insertEdge(eq(actor), eq(target), any());
            verify(records).insertRecord(argThat(row -> record(row, actor, target, FollowRecordType.FOLLOW)));
            verify(redDots, times(friendCount == 1 ? 4 : 2)).markUnread(anyString(), any());
            verify(outbox).enqueueBatch(eq(actor), argThat(frames -> frames.size() == 2));
            verify(outbox).enqueueBatch(eq(target), argThat(frames -> frames.size() == 3));
        } else {
            String from = nextOut < outgoing ? actor : target;
            String to = nextOut < outgoing ? target : actor;
            verify(follows).deleteByPair(from, to);
            verify(records).insertRecord(argThat(row -> record(row, from, to, FollowRecordType.UNFOLLOW)));
            verifyNoInteractions(redDots, outbox);
        }
    }

    /** 前两次锁冲突回滚，第三次成功时只登记一条流水和两组通知。 */
    @Test
    void onlySuccessfulAttemptNotifies() {
        when(accounts.lockRelationAccount("11111111"))
                .thenThrow(new PessimisticLockingFailureException("first"))
                .thenThrow(new PessimisticLockingFailureException("second"))
                .thenReturn(account(1L, "11111111", AccountStatus.NORMAL));
        relations.follow("22222222", "11111111");
        verify(transactions, times(3)).getTransaction(any());
        verify(records).insertRecord(any());
        verify(outbox, times(2)).enqueueBatch(anyString(), any());
    }
}
