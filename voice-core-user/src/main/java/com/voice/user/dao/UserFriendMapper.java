package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserFriendDO;
import com.voice.user.model.FriendListRow;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 维护有效互关的双向记录，按名单所属用户查询好友及数量。
 *
 * @author scx
 */
@Mapper
public interface UserFriendMapper extends BaseMapper<UserFriendDO> {
    /** 只读取锁内这对账号的两条有效关注，首次互关与解除拉黑采用相同的排序依据。 */
    @Insert("""
            INSERT INTO user_friend (user_id, friend_user_id, friend_at, sort_follow_id)
            SELECT f.follower_id, f.following_id, GREATEST(f.created, r.created), GREATEST(f.id, r.id)
            FROM user_follow f
            INNER JOIN user_follow r ON r.follower_id = f.following_id AND r.following_id = f.follower_id
            WHERE f.relation_status = 'ACTIVE' AND r.relation_status = 'ACTIVE'
              AND ((f.follower_id = #{actor} AND f.following_id = #{peer})
                OR (f.follower_id = #{peer} AND f.following_id = #{actor}))
            """)
    int insertPair(@Param("actor") String actor, @Param("peer") String peer);

    /** 取关、移除粉丝或首次拉黑均移除双方的名单项。 */
    @Delete("""
            DELETE FROM user_friend
            WHERE (user_id = #{actor} AND friend_user_id = #{peer})
               OR (user_id = #{peer} AND friend_user_id = #{actor})
            """)
    int deletePair(@Param("actor") String actor, @Param("peer") String peer);

    /** 注销时同时清理本人名单和其他人名单中的本人。 */
    @Delete("DELETE FROM user_friend WHERE user_id = #{userId} OR friend_user_id = #{userId}")
    void deleteByUserId(@Param("userId") String userId);

    /** 每人只统计本人方向，避免双向记录重复计数。 */
    @Select("SELECT COUNT(*) FROM user_friend WHERE user_id = #{userId}")
    int countByUserId(@Param("userId") String userId);

    /** 在分页前排除已注销账号并匹配关键词，游标和排序均使用原关注时间及编号。 */
    @Select("""
            <script>
            SELECT f.sort_follow_id, a.user_id, a.nickname, a.avatar_key, f.friend_at
            FROM user_friend f
            INNER JOIN user_account a ON a.user_id = f.friend_user_id AND a.status &lt;&gt; 'CANCELLED'
            WHERE f.user_id = #{userId}
            """ + UserFollowMapper.PEER_KEYWORD + """
            <if test="friendAt != null and sortFollowId != null">
              AND (f.friend_at &lt; #{friendAt}
                   OR (f.friend_at = #{friendAt} AND f.sort_follow_id &lt; #{sortFollowId}))
            </if>
            ORDER BY f.friend_at DESC, f.sort_follow_id DESC
            LIMIT #{limit}
            </script>
            """)
    List<FriendListRow> listFriend(@Param("userId") String userId, @Param("keyword") String keyword,
                                   @Param("friendAt") LocalDateTime friendAt, @Param("sortFollowId") Long sortFollowId,
                                   @Param("limit") int limit);
}
