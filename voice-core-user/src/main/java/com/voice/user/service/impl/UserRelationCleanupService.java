package com.voice.user.service.impl;

import com.voice.user.dao.UserBlacklistMapper;
import com.voice.common.text.AppClock;
import com.voice.user.dao.UserFollowMapper;
import com.voice.user.dao.UserFollowRecordMapper;
import com.voice.user.dao.UserFriendMapper;
import com.voice.user.dao.UserRedDotMapper;
import java.util.List;
import java.util.TreeSet;
import org.springframework.stereotype.Service;

/**
 * 清除注销用户的关注、好友、黑名单和个人红点，按剩余关系校准受影响用户的统计。
 *
 * @author scx
 */
@Service
class UserRelationCleanupService {
    /** 注销时同时清理仅有拉黑关系的双方。 */
    private final UserBlacklistMapper blocks;
    /** 双向关注关系。 */
    private final UserFollowMapper follows;
    /** 本人名单及对方名单中的本人。 */
    private final UserFriendMapper friends;
    /** 取关历史。 */
    private final UserFollowRecordMapper records;
    /** 本人红点。 */
    private final UserRedDotMapper dots;
    /** 关系数量校准。 */
    private final RelationStatsSupport stats;

    /** 注入用户库关系组件。 */
    UserRelationCleanupService(UserFollowMapper follows, UserFriendMapper friends, UserFollowRecordMapper records,
                               UserRedDotMapper dots, RelationStatsSupport stats, UserBlacklistMapper blocks) {
        this.blocks = blocks;
        this.follows = follows;
        this.friends = friends;
        this.records = records;
        this.dots = dots;
        this.stats = stats;
    }

    /** 本人也参与加锁和统计归零，互关双方只需锁一次。 */
    List<String> affectedUsers(String userId) {
        var ids = new TreeSet<>(follows.peers(userId));
        ids.addAll(blocks.peers(userId));
        ids.add(userId);
        return List.copyOf(ids);
    }

    /** 调用方已取得全部账号锁，避免与关注、取消关注和定时校准交叉写入。 */
    void clear(String userId, List<String> ids) {
        var now = AppClock.now();
        if (ids.size() > 1) {
            // 流水与实际删除必须一一对应，不单独触发红点和用户通知。
            int recorded = records.recordCancellation(userId, now);
            int deleted = follows.deleteFollowing(userId) + follows.deleteFollowers(userId);
            if (recorded != deleted) {
                throw new IllegalStateException("注销取关流水数量与删除关系数量不一致");
            }
        }
        // 好友记录不另记取关流水，统计重算前必须先删除两个方向。
        friends.deleteByUserId(userId);
        blocks.clear(userId);
        dots.deleteByUserId(userId);
        stats.recalculateBatch(ids, now);
    }
}
