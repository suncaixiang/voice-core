package com.voice.user.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.text.AppClock;
import com.voice.user.dao.UserFollowMapper;
import com.voice.user.dao.UserFollowRecordMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserFollowRecordDO;
import com.voice.user.enums.FollowRecordType;
import com.voice.user.model.RelationLimits;
import com.voice.user.model.UserStatisticsView;
import com.voice.user.service.BizOutboxPublisher;
import com.voice.user.service.RedDotService;
import com.voice.user.service.UserRelationLimitService;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 在双方账号锁内按明确的关注方向更新关系、计数、流水和通知。
 *
 * @author scx
 */
@Component
class RelationWriter {
    /** 单向关注关系。 */
    private final UserFollowMapper follows;
    /** 互关建立和解除与关注变更同事务。 */
    private final FriendshipWriter friendships;
    /** 变更流水。 */
    private final UserFollowRecordMapper records;
    /** 双方计数。 */
    private final RelationStatsSupport stats;
    /** 新增关注的实时名额。 */
    private final UserRelationLimitService limits;
    /** 新增关注的红点。 */
    private final RedDotService redDots;
    /** 事务内出站消息。 */
    private final BizOutboxPublisher outbox;
    /** 通知编码。 */
    private final ObjectMapper json;

    /** 关系变更统一维护流水、计数和提交后的通知。 */
    RelationWriter(UserFollowMapper follows,
                   FriendshipWriter friendships,
                   UserFollowRecordMapper records,
                   RelationStatsSupport stats,
                   UserRelationLimitService limits,
                   RedDotService redDots,
                   BizOutboxPublisher outbox,
                   ObjectMapper json) {
        this.follows = follows;
        this.friendships = friendships;
        this.records = records;
        this.stats = stats;
        this.limits = limits;
        this.redDots = redDots;
        this.outbox = outbox;
        this.json = json;
    }

    /** 新增关注时先确认关系缺失，再查限额并写入通知。 */
    void follow(UserAccountDO follower, UserAccountDO following) {
        String from = follower.getUserId();
        String to = following.getUserId();
        if (follows.countPair(from, to) > 0) {
            return;
        }
        boolean mutual = follows.countPair(to, from) > 0;
        int friendDelta = mutual ? 1 : 0;
        UserStatisticsView source = stats.countsForChange(from, 1, 0L, friendDelta);
        RelationLimits snapshot = limits.forFollow();
        snapshot.assertFollowing(source.getFollowingCount());
        UserStatisticsView target = stats.countsForChange(to, 0, 1L, friendDelta);
        // 仅互关时同时消耗双方的好友名额。
        if (mutual) {
            snapshot.assertFriend(source.getFriendCount());
            snapshot.assertTargetFriend(target.getFriendCount());
        }
        LocalDateTime now = AppClock.now();
        requireChanged(follows.insertEdge(from, to, now));
        if (mutual) {
            // 后写入的关注主键已经生成，此时可以确定双方共同的游标。
            friendships.establish(from, to);
        }
        saveChange(from, to, FollowRecordType.FOLLOW, source, target, friendDelta, now);
        FollowFrames.notifyFollow(redDots, outbox, json, follower, following, mutual);
    }

    /** 取关和移除粉丝共用单向删除，原关注人始终在前。 */
    void remove(String from, String to) {
        if (follows.countPair(from, to) == 0) {
            return;
        }
        // 删除不检查上限，不给对方发送新增关注的红点。
        int friendDelta = follows.countPair(to, from) > 0 ? -1 : 0;
        var source = stats.countsForChange(from, -1, 0L, friendDelta);
        var target = stats.countsForChange(to, 0, -1L, friendDelta);
        LocalDateTime now = AppClock.now();
        requireChanged(follows.deleteByPair(from, to));
        if (friendDelta != 0) {
            // 移除粉丝与主动取关都会让双方失去好友资格，保留另一条关注。
            friendships.remove(from, to);
        }
        saveChange(from, to, FollowRecordType.UNFOLLOW, source, target, friendDelta, now);
    }

    /** 实际写入后按照流水方向同步双方的增量。 */
    private void saveChange(String from, String to, FollowRecordType type, UserStatisticsView source,
                            UserStatisticsView target, int friendDelta, LocalDateTime now) {
        int sign = type.delta();
        insertRecord(from, to, type, now);
        stats.saveCounts(from, source, sign, 0L, friendDelta, now);
        stats.saveCounts(to, target, 0, sign, friendDelta, now);
    }

    /** 锁内确认的关系变化必须恰好影响一行，否则回滚本次统计。 */
    private static void requireChanged(int changed) {
        if (changed != 1) {
            throw new IllegalStateException("Expected one follow edge to change");
        }
    }

    /**
     * 写入关注或取关流水。只记动作。和边、数量同一事务。
     *
     * @param followerId  关注人主键
     * @param followingId 被关注人主键
     * @param recordType  关注或取关
     * @param created     本次变更时间
     */
    private void insertRecord(String followerId, String followingId, FollowRecordType recordType, LocalDateTime created) {
        UserFollowRecordDO row = new UserFollowRecordDO();
        row.setFollowerId(followerId);
        row.setFollowingId(followingId);
        row.setRecordType(recordType.name());
        row.setCreated(created);
        records.insertRecord(row);
    }
}
