package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.enums.MomentStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户动态。
 *
 * @author scx
 */
@Mapper
public interface UserMomentMapper extends BaseMapper<UserMomentDO> {
    /**
     * 广场。只看审核完成、作者仍在且未注销的帖。按主键倒序。多取一条用来判断有没有下一页。
     *
     * @param id    上一页最后一条主键。首页为空
     * @param limit 本页条数加 1
     * @return 动态
     */
    @Select("<script>SELECT m.* FROM user_moment m "
            + "INNER JOIN user_account a ON a.user_id = m.user_id AND a.status &lt;&gt; 'CANCELLED' "
            + "WHERE m.status = '" + MomentStatus.COMPLETED_CODE + "' "
            + "<if test=\"id != null\">AND m.id &lt; #{id}</if> "
            + "ORDER BY m.id DESC LIMIT #{limit}</script>")
    List<UserMomentDO> listSquare(@Param("id") Long id, @Param("limit") int limit);

    /**
     * 关注的人已审核完成的动态。作者已注销或账号已删的不返回。按主键倒序。多取一条用来判断有没有下一页。
     *
     * @param userId 当前用户 8 位号
     * @param id     上一页最后一条主键。首页为空
     * @param limit  本页条数加 1
     * @return 动态
     */
    @Select("<script>SELECT m.* FROM user_moment m "
            + "INNER JOIN user_follow f ON f.following_id = m.user_id "
            + "INNER JOIN user_account a ON a.user_id = m.user_id AND a.status &lt;&gt; 'CANCELLED' "
            + "WHERE f.follower_id = #{userId} AND f.relation_status = 'ACTIVE' AND m.status = '" + MomentStatus.COMPLETED_CODE + "' "
            + "<if test=\"id != null\">AND m.id &lt; #{id}</if> "
            + "ORDER BY m.id DESC LIMIT #{limit}</script>")
    List<UserMomentDO> listFollowing(@Param("userId") String userId, @Param("id") Long id, @Param("limit") int limit);

    /** 按动态主键倒序读取互关好友的已完成动态，分页前排除已注销的作者。 */
    @Select("""
            <script>
            SELECT m.* FROM user_moment m
            INNER JOIN user_follow mine ON mine.following_id = m.user_id
            INNER JOIN user_follow peer ON peer.follower_id = m.user_id AND peer.following_id = mine.follower_id
            INNER JOIN user_account a ON a.user_id = m.user_id AND a.status &lt;&gt; 'CANCELLED'
            WHERE mine.follower_id = #{userId} AND mine.relation_status = 'ACTIVE'
              AND peer.relation_status = 'ACTIVE' AND m.status = 'COMPLETED'
            <if test="id != null">AND m.id &lt; #{id}</if>
            ORDER BY m.id DESC LIMIT #{limit}
            </script>
            """)
    List<UserMomentDO> listFriends(@Param("userId") String userId, @Param("id") Long id, @Param("limit") int limit);

    /**
     * 主页动态，仅本人包含上传中。按主键倒序。多取一条用来判断有没有下一页。
     *
     * @param owner  是否作者本人
     * @param userId 作者 8 位号
     * @param id     上一页最后一条主键。首页为空
     * @param limit  本页条数加 1
     * @return 动态
     */
    @Select("<script>SELECT * FROM user_moment "
            + "WHERE user_id = #{userId} AND (status = 'COMPLETED' "
            + "<if test='owner'>OR status = 'PENDING'</if>) "
            + "<if test=\"id != null\">AND id &lt; #{id}</if> "
            + "ORDER BY id DESC LIMIT #{limit}</script>")
    List<UserMomentDO> listProfile(@Param("userId") String userId, @Param("owner") boolean owner,
                                    @Param("id") Long id, @Param("limit") int limit);

    /** 点赞记录与计数一起提交，动态已不可见时由调用方回滚。 */
    @Update("UPDATE user_moment SET like_count=like_count+1 WHERE id=#{id} AND status='COMPLETED'")
    int incrementLikeCount(@Param("id") long id);

    /** 仅撤销有效动态的已有点赞。 */
    @Update("UPDATE user_moment SET like_count=like_count-1 WHERE id=#{id} AND status='COMPLETED' AND like_count>0")
    int decrementLikeCount(@Param("id") long id);

    /** 写一级评论前已持有动态写锁。 */
    @Update("UPDATE user_moment SET comment_count=comment_count+1 WHERE id=#{id} AND status='COMPLETED'")
    int incrementCommentCount(@Param("id") long id);

    /** 删除根评论成功后只减一次。 */
    @Update("UPDATE user_moment SET comment_count=comment_count-1 WHERE id=#{id} AND comment_count>0")
    int decrementCommentCount(@Param("id") long id);

    /** 回复只依赖动态仍可见，共享锁允许不同评论同时回复。 */
    @Select("SELECT * FROM user_moment WHERE id=#{id} FOR SHARE")
    UserMomentDO share(@Param("id") long id);

    /** 更新计数或图片结论前直接取得动态写锁。 */
    @Select("SELECT * FROM user_moment WHERE id=#{id} FOR UPDATE")
    UserMomentDO lockForUpdate(@Param("id") long id);

    /** 只记录首次删除，不回写旧计数及审核状态。 */
    @Update("""
            UPDATE user_moment SET status='DELETED', deleted_at=#{time}, deleted_by_type=#{type}, deleted_by_id=#{operator}
            WHERE id=#{id} AND status!='DELETED'
            """)
    int markDeleted(@Param("id") long id, @Param("time") LocalDateTime time,
                    @Param("type") String type, @Param("operator") String operator);

    /** 仅变更仍有效的动态，防止迟到的审核覆盖删除。 */
    @Update("UPDATE user_moment SET status=#{status} WHERE id=#{id} AND status!='DELETED'")
    int updateReviewStatus(@Param("id") long id, @Param("status") String status);
}
