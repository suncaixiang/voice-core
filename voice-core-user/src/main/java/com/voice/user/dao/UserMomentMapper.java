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
            + "WHERE f.follower_id = #{userId} AND m.status = '" + MomentStatus.COMPLETED_CODE + "' "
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
            WHERE mine.follower_id = #{userId} AND m.status = 'COMPLETED'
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

    /**
     * 点赞成功后加一。
     *
     * @param id       动态主键
     * @param modified 更新时间
     * @return 更新行数
     */
    @Update("UPDATE user_moment SET like_count = like_count + 1, modified = #{modified} WHERE id = #{id}")
    int incrementLikeCount(@Param("id") long id, @Param("modified") LocalDateTime modified);

    /**
     * 取消点赞后减一，下限为 0。
     *
     * @param id       动态主键
     * @param modified 更新时间
     * @return 更新行数
     */
    @Update("UPDATE user_moment SET like_count = like_count - 1, modified = #{modified} "
            + "WHERE id = #{id} AND like_count > 0")
    int decrementLikeCount(@Param("id") long id, @Param("modified") LocalDateTime modified);

    /**
     * 新增一条未删除的一级评论后加计数。回复不加。
     *
     * @param id       动态主键
     * @param delta    增加的一级评论条数
     * @param modified 更新时间
     * @return 更新行数
     */
    @Update("UPDATE user_moment SET comment_count = comment_count + #{delta}, modified = #{modified} WHERE id = #{id}")
    int incrementCommentCount(@Param("id") long id, @Param("delta") int delta, @Param("modified") LocalDateTime modified);

    /**
     * 软删一级评论后扣减条数，下限为 0。回复被删不走这里。
     *
     * @param id       动态主键
     * @param delta    本次新删的一级评论条数
     * @param modified 更新时间
     * @return 更新行数
     */
    @Update("UPDATE user_moment SET comment_count = IF(comment_count >= #{delta}, comment_count - #{delta}, 0), "
            + "modified = #{modified} WHERE id = #{id}")
    int decrementCommentCount(@Param("id") long id, @Param("delta") int delta, @Param("modified") LocalDateTime modified);

    /** 审核时按动态主键串行处理多张图片的结论。 */
    @Select("SELECT * FROM user_moment WHERE id = #{id} FOR UPDATE")
    UserMomentDO lockForReview(@Param("id") long id);

    /** 仅变更仍有效的动态，防止迟到的审核覆盖删除。 */
    @Update("UPDATE user_moment SET status = #{status}, modified = #{modified} "
            + "WHERE id = #{id} AND status != 'DELETED'")
    int updateReviewStatus(@Param("id") long id, @Param("status") String status,
                           @Param("modified") LocalDateTime modified);
}
