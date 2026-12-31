package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserStatisticsDO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户关注统计。
 *
 * @author scx
 */
@Mapper
public interface UserStatisticsMapper extends BaseMapper<UserStatisticsDO> {
    /** 按账号集合聚合双向关系，左连接保留最后一条关系已删除的用户。 */
    @Select("""
            <script>
            SELECT a.user_id, COALESCE(outgoing.num, 0) AS following_count,
                   COALESCE(incoming.num, 0) AS follower_count, COALESCE(friends.num, 0) AS friend_count
            FROM user_account a
            LEFT JOIN (
                SELECT follower_id, COUNT(*) AS num FROM user_follow WHERE relation_status = 'ACTIVE' AND follower_id IN
                <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                GROUP BY follower_id
            ) outgoing ON outgoing.follower_id = a.user_id
            LEFT JOIN (
                SELECT following_id, COUNT(*) AS num FROM user_follow WHERE relation_status = 'ACTIVE' AND following_id IN
                <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                GROUP BY following_id
            ) incoming ON incoming.following_id = a.user_id
            LEFT JOIN (
                SELECT user_id, COUNT(*) AS num FROM user_friend WHERE user_id IN
                <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                GROUP BY user_id
            ) friends ON friends.user_id = a.user_id
            WHERE a.user_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY a.user_id
            </script>
            """)
    List<UserStatisticsDO> countRelations(@Param("ids") List<String> ids);

    /** 仅重置本批关联账号的统计，缺行时一并补齐。 */
    @Insert("""
            <script>
            INSERT INTO user_statistics(user_id, following_count, follower_count, friend_count, modified) VALUES
            <foreach collection="rows" item="row" separator=",">
                (#{row.userId}, #{row.followingCount}, #{row.followerCount}, #{row.friendCount}, #{now})
            </foreach>
            ON DUPLICATE KEY UPDATE following_count = VALUES(following_count),
                follower_count = VALUES(follower_count), friend_count = VALUES(friend_count), modified = #{now}
            </script>
            """)
    void replaceBatch(@Param("rows") List<UserStatisticsDO> rows, @Param("now") LocalDateTime now);

    /**
     * 按 8 位用户号取统计行。
     *
     * @param userId 8 位用户号
     * @return 统计行，没有时为空
     */
    @Select("SELECT id, user_id, following_count, follower_count, friend_count, modified "
            + "FROM user_statistics WHERE user_id = #{userId} LIMIT 1")
    UserStatisticsDO getByUserId(@Param("userId") String userId);

    /**
     * 注册时插入 0 行。已经有行时忽略。
     *
     * @param userId   8 位用户号
     * @param modified 写入时间
     * @return 新写入行数
     */
    @Insert("INSERT IGNORE INTO user_statistics (user_id, following_count, follower_count, friend_count, modified) "
            + "VALUES (#{userId}, 0, 0, 0, #{modified})")
    int insertIgnore(@Param("userId") String userId, @Param("modified") LocalDateTime modified);

    /**
     * 写入三列统计。调用方必须持有对应账号行的锁。
     */
    @Insert("""
            INSERT INTO user_statistics (user_id, following_count, follower_count, friend_count, modified)
            VALUES (#{userId}, #{followingCount}, #{followerCount}, #{friendCount}, #{modified})
            ON DUPLICATE KEY UPDATE following_count = #{followingCount},
                follower_count = #{followerCount}, friend_count = #{friendCount}, modified = #{modified}
            """)
    int replaceCounts(@Param("userId") String userId,
                      @Param("followingCount") int followingCount,
                      @Param("followerCount") long followerCount,
                      @Param("friendCount") int friendCount,
                      @Param("modified") LocalDateTime modified);

    /**
     * 按 8 位号批量取统计。本页账号一次查出。
     *
     * @param userIds 8 位用户号
     * @return 统计行
     */
    @Select("""
            <script>
            SELECT id, user_id, following_count, follower_count, friend_count, modified
            FROM user_statistics
            WHERE user_id IN
            <foreach collection="userIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<UserStatisticsDO> listByUserIds(@Param("userIds") List<String> userIds);
}
