package com.voice.user.service.impl;

import com.voice.user.dao.UserFollowMapper;
import com.voice.user.dao.UserFriendMapper;
import com.voice.user.dao.UserStatisticsMapper;
import com.voice.user.dataobject.UserStatisticsDO;
import com.voice.user.model.UserStatisticsView;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 用户关系统计。写入和校准由调用方在账号锁内执行。
 *
 * @author scx
 */
@Component
final class RelationStatsSupport {
    /** 注销时分批重算，调用方已按用户号升序锁定所有相关账号。 */
    void recalculateBatch(List<String> users, LocalDateTime now) {
        for (int start = 0; start < users.size(); start += 200) {
            var rows = stats.countRelations(users.subList(start, Math.min(start + 200, users.size())));
            if (!rows.isEmpty()) {
                stats.replaceBatch(rows, now);
            }
        }
    }

    /** 用户统计行。 */
    private final UserStatisticsMapper stats;
    /** 统计行缺失或需要校准时读取的关系边。 */
    private final UserFollowMapper follows;
    /** 好友数只计算本人视角的有效记录。 */
    private final UserFriendMapper friends;

    /**
     * 注入统计行和关系边查询。
     */
    RelationStatsSupport(UserStatisticsMapper stats, UserFollowMapper follows, UserFriendMapper friends) {
        this.stats = stats;
        this.follows = follows;
        this.friends = friends;
    }

    /**
     * 读取统计快照，缺行时返回零值。
     */
    UserStatisticsView statistics(String userId) {
        return toView(stats.getByUserId(userId));
    }

    /**
     * 批量读取已经存在的统计快照。
     */
    Map<String, UserStatisticsView> batchStatistics(Collection<String> userIds) {
        Map<String, UserStatisticsView> result = new ConcurrentHashMap<>();
        if (userIds == null || userIds.isEmpty()) {
            return result;
        }
        List<String> ids = new ArrayList<>();
        for (String id : userIds) {
            if (id != null && !id.isBlank()) {
                ids.add(id);
            }
        }
        if (ids.isEmpty()) {
            return result;
        }
        // 没有统计行的用户号不出现在结果里，调用方按 0 处理。
        for (UserStatisticsDO row : stats.listByUserIds(ids)) {
            result.put(row.getUserId(), toView(row));
        }
        return result;
    }

    /**
     * 以当前方向边重建统计。调用方持有该账号锁。
     */
    void recalculate(String userId, LocalDateTime now) {
        saveCounts(userId, countEdges(userId), 0, 0L, 0, now);
    }

    /**
     * 取计数基数，历史行缺失或无法扣减时按真实关系恢复。
     */
    UserStatisticsView countsForChange(String userId, int followingDelta, long followerDelta,
                                       int friendDelta) {
        UserStatisticsDO row = stats.getByUserId(userId);
        UserStatisticsView counts = toView(row);
        // 历史数据缺行或扣减将使计数为负时，先用锁内的真实关系恢复基数。
        if (row == null || counts.getFollowingCount() + (long) followingDelta < 0
                || counts.getFollowerCount() < -followerDelta
                || counts.getFriendCount() + (long) friendDelta < 0) {
            return countEdges(userId);
        }
        return counts;
    }

    /**
     * 持有账号锁时按当前关系边重算三列。
     */
    private UserStatisticsView countEdges(String userId) {
        return UserStatisticsView.counts(follows.countFollowing(userId), follows.countFollower(userId),
                friends.countByUserId(userId));
    }

    /**
     * 将本次变更后的计数整体写回，缺行时补建。
     */
    void saveCounts(String userId, UserStatisticsView counts, int followingDelta, long followerDelta,
                    int friendDelta, LocalDateTime now) {
        stats.replaceCounts(userId, Math.addExact(counts.getFollowingCount(), followingDelta),
                Math.addExact(counts.getFollowerCount(), followerDelta),
                Math.addExact(counts.getFriendCount(), friendDelta), now);
    }

    /**
     * 统计行转成三个数量。没有行或字段为空时按 0，不插入。
     *
     * @param row 统计行
     * @return 关注数、粉丝数、好友数
     */
    private static UserStatisticsView toView(UserStatisticsDO row) {
        // 没有统计行按 0 展示。查询时不插入，写数量时才会建行。
        if (row == null) {
            return UserStatisticsView.counts(0, 0L, 0);
        }
        return UserStatisticsView.counts(count(row.getFollowingCount()),
                row.getFollowerCount() == null ? 0L : row.getFollowerCount(),
                count(row.getFriendCount()));
    }

    /**
     * 空整数当 0。给上限判断和展示用。
     *
     * @param value 库里的计数
     * @return 非负整数
     */
    private static int count(Integer value) {
        return value == null ? 0 : value;
    }
}
