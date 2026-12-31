package com.voice.user.dao;

import com.voice.user.enums.UserFollowStatus;
import org.apache.ibatis.annotations.Update;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserFollowDO;
import com.voice.user.model.RelationEdge;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户关注边。取消关注物理删除。
 *
 * @author scx
 */
@Mapper
public interface UserFollowMapper extends BaseMapper<UserFollowDO> {
    /** 双方任一方向，限定要切换的关系状态。 */
    String PAIR = " WHERE relation_status=#{expected} AND ((follower_id=#{actor} AND following_id=#{peer})"
            + " OR (follower_id=#{peer} AND following_id=#{actor}))";

    /** 只有实际存在的关注才影响名额和统计。 */
    @Select("SELECT follower_id FROM user_follow" + PAIR)
    List<String> sources(@Param("actor") String actor, @Param("peer") String peer,
                         @Param("expected") UserFollowStatus expected);

    /** 冻结或恢复已有记录，不改变时间和关注顺序。 */
    @Update("UPDATE user_follow SET relation_status=#{next}" + PAIR)
    int changeStatus(@Param("actor") String actor, @Param("peer") String peer,
                     @Param("expected") UserFollowStatus expected, @Param("next") UserFollowStatus next);

    /** 三类名单都用 a 指代对方账号。分页前按字面量匹配，数字也可命中昵称，% 和 _ 不作通配符。 */
    String PEER_KEYWORD = """
            <if test="keyword != null">
              AND (LOCATE(#{keyword}, a.user_id) > 0 OR LOCATE(#{keyword}, a.nickname) > 0)
            </if>
            """;

    /** 查询所有关联用户，互相关注仅计一次。 */
    @Select("""
            SELECT following_id FROM user_follow WHERE follower_id = #{userId}
            UNION SELECT follower_id FROM user_follow WHERE following_id = #{userId}
            """)
    List<String> peers(@Param("userId") String userId);

    /** 注销后释放本人关注名额。 */
    @Delete("DELETE FROM user_follow WHERE follower_id = #{userId}")
    int deleteFollowing(@Param("userId") String userId);

    /** 注销后移除所有指向该账号的关注。 */
    @Delete("DELETE FROM user_follow WHERE following_id = #{userId}")
    int deleteFollowers(@Param("userId") String userId);

    /**
     * 写入一条关注。调用方持有双方账号锁，并已确认关系不存在。
     *
     * @param followerId  关注人
     * @param followingId 被关注人
     * @param created     关注时间
     * @return 新写入行数
     */
    @Insert("INSERT INTO user_follow (follower_id, following_id, created) "
            + "VALUES (#{followerId}, #{followingId}, #{created})")
    int insertEdge(@Param("followerId") String followerId, @Param("followingId") String followingId,
                   @Param("created") LocalDateTime created);

    /**
     * 取消关注。没有这条关系时删除 0 行。
     *
     * @param followerId  关注人
     * @param followingId 被关注人
     * @return 删除行数
     */
    @Delete("DELETE FROM user_follow WHERE follower_id = #{followerId} AND following_id = #{followingId} AND relation_status = 'ACTIVE'")
    int deleteByPair(@Param("followerId") String followerId, @Param("followingId") String followingId);

    /**
     * 这对账号是否已有关注边。
     *
     * @param followerId  关注人
     * @param followingId 被关注人
     * @return 已关注为 1，否则为 0
     */
    @Select("SELECT COUNT(*) FROM user_follow WHERE follower_id = #{followerId} AND following_id = #{followingId} AND relation_status = 'ACTIVE'")
    int countPair(@Param("followerId") String followerId, @Param("followingId") String followingId);

    /**
     * 当前用户对这些账号的关注和被关注。一次查出本页两边的边。
     *
     * @param userId  当前用户 8 位号
     * @param peerIds 对方 8 位号
     * @return 边
     */
    @Select("""
            <script>
            SELECT follower_id, following_id, created, id FROM user_follow
            WHERE relation_status = 'ACTIVE' AND ((follower_id = #{userId} AND following_id IN
            <foreach collection="peerIds" item="id" open="(" separator="," close=")">#{id}</foreach>)
               OR (following_id = #{userId} AND follower_id IN
            <foreach collection="peerIds" item="id" open="(" separator="," close=")">#{id}</foreach>))
            </script>
            """)
    List<RelationEdge> listEdges(@Param("userId") String userId, @Param("peerIds") List<String> peerIds);

    /**
     * 我关注的人，按关注时间倒序。排除已注销。
     *
     * @param userId  当前用户 8 位号
     * @param keyword 对方用户号或昵称包含的关键词，未搜索时为空
     * @param created 游标时间。首页为空
     * @param id      游标主键。首页为空
     * @param limit   本页条数加 1
     * @return 关注边
     */
    @Select("""
            <script>
            SELECT f.id, f.relation_status, f.follower_id, f.following_id, f.created
            FROM user_follow f
            INNER JOIN user_account a ON a.user_id = f.following_id AND a.status &lt;&gt; 'CANCELLED'
            WHERE f.follower_id = #{userId} AND f.relation_status = 'ACTIVE'
            """ + PEER_KEYWORD + """
            <if test="created != null and id != null">
              AND (f.created &lt; #{created} OR (f.created = #{created} AND f.id &lt; #{id}))
            </if>
            ORDER BY f.created DESC, f.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<UserFollowDO> listFollowing(@Param("userId") String userId,
                                     @Param("keyword") String keyword,
                                     @Param("created") LocalDateTime created,
                                     @Param("id") Long id,
                                     @Param("limit") int limit);

    /**
     * 关注我的人，按关注时间倒序。排除已注销。
     *
     * @param userId  当前用户 8 位号
     * @param keyword 对方用户号或昵称包含的关键词，未搜索时为空
     * @param created 游标时间。首页为空
     * @param id      游标主键。首页为空
     * @param limit   本页条数加 1
     * @return 粉丝边
     */
    @Select("""
            <script>
            SELECT f.id, f.relation_status, f.follower_id, f.following_id, f.created
            FROM user_follow f
            INNER JOIN user_account a ON a.user_id = f.follower_id AND a.status &lt;&gt; 'CANCELLED'
            WHERE f.following_id = #{userId} AND f.relation_status = 'ACTIVE'
            """ + PEER_KEYWORD + """
            <if test="created != null and id != null">
              AND (f.created &lt; #{created} OR (f.created = #{created} AND f.id &lt; #{id}))
            </if>
            ORDER BY f.created DESC, f.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<UserFollowDO> listFollower(@Param("userId") String userId,
                                    @Param("keyword") String keyword,
                                    @Param("created") LocalDateTime created,
                                    @Param("id") Long id,
                                    @Param("limit") int limit);

    /**
     * 互相关注的好友。按较晚的关注时间和稳定 id 倒序。排除已注销。
     *
     * @param userId  当前用户 8 位号
     * @param keyword 对方用户号或昵称包含的关键词，未搜索时为空
     * @param created 游标时间。首页为空
     * @param id      游标稳定 id。首页为空
     * @param limit   本页条数加 1
     * @return 好友边，id 为排序用的稳定 id，following_id 为对方
     */
    @Select("""
            <script>
            SELECT GREATEST(mine.id, peer.id) AS id,
                   mine.follower_id AS follower_id,
                   mine.following_id AS following_id,
                   GREATEST(mine.created, peer.created) AS created
            FROM user_follow mine
            INNER JOIN user_follow peer
              ON peer.follower_id = mine.following_id
             AND peer.following_id = mine.follower_id
            INNER JOIN user_account a ON a.user_id = mine.following_id AND a.status &lt;&gt; 'CANCELLED'
            WHERE mine.follower_id = #{userId} AND mine.relation_status = 'ACTIVE' AND peer.relation_status = 'ACTIVE'
            """ + PEER_KEYWORD + """
            <if test="created != null and id != null">
              AND (GREATEST(mine.created, peer.created) &lt; #{created}
                   OR (GREATEST(mine.created, peer.created) = #{created}
                       AND GREATEST(mine.id, peer.id) &lt; #{id}))
            </if>
            ORDER BY GREATEST(mine.created, peer.created) DESC, GREATEST(mine.id, peer.id) DESC
            LIMIT #{limit}
            </script>
            """)
    List<UserFollowDO> listFriend(@Param("userId") String userId,
                                  @Param("keyword") String keyword,
                                  @Param("created") LocalDateTime created,
                                  @Param("id") Long id,
                                  @Param("limit") int limit);

    /**
     * 关注数。校准用。
     *
     * @param userId 8 位用户号
     * @return 关注数
     */
    @Select("SELECT COUNT(*) FROM user_follow WHERE follower_id = #{userId} AND relation_status = 'ACTIVE'")
    int countFollowing(@Param("userId") String userId);

    /**
     * 粉丝数。校准用。
     *
     * @param userId 8 位用户号
     * @return 粉丝数
     */
    @Select("SELECT COUNT(*) FROM user_follow WHERE following_id = #{userId} AND relation_status = 'ACTIVE'")
    long countFollower(@Param("userId") String userId);

    /**
     * 互相关注的好友数。校准用。
     *
     * @param userId 8 位用户号
     * @return 好友数
     */
    @Select("""
            SELECT COUNT(*) FROM user_follow mine
            INNER JOIN user_follow peer
              ON peer.follower_id = mine.following_id
             AND peer.following_id = mine.follower_id
            WHERE mine.follower_id = #{userId} AND mine.relation_status = 'ACTIVE' AND peer.relation_status = 'ACTIVE'
            """)
    int countFriend(@Param("userId") String userId);
}
