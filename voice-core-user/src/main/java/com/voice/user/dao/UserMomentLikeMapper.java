package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserMomentLikeDO;
import com.voice.user.model.MomentLikeView;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 动态点赞。
 *
 * @author scx
 */
@Mapper
public interface UserMomentLikeMapper extends BaseMapper<UserMomentLikeDO> {
    /**
     * 写入一条点赞。已经赞过时忽略，调用方按返回行数判断是否要加计数。
     *
     * @param momentId  动态主键
     * @param userId  点赞人 8 位号
     * @param created 点赞时间
     * @return 新写入行数
     */
    @Insert("INSERT IGNORE INTO user_moment_like (moment_id, user_id, created) "
            + "VALUES (#{momentId}, #{userId}, #{created})")
    int insertIgnore(@Param("momentId") long momentId, @Param("userId") String userId,
                     @Param("created") LocalDateTime created);

    /**
     * 取消本人对这条动态的点赞。
     *
     * @param momentId  动态主键
     * @param userId 点赞人 8 位号
     * @return 删除行数
     */
    @Delete("DELETE FROM user_moment_like WHERE moment_id = #{momentId} AND user_id = #{userId}")
    int deleteByMomentAndUser(@Param("momentId") long momentId, @Param("userId") String userId);

    /** 先排除缺失和已注销的点赞人，再按本动态的点赞主键倒序取一页及下一条。 */
    @Select("""
            <script>
            SELECT l.id, l.user_id, a.nickname, a.avatar_key, l.created AS liked_at
            FROM user_moment_like l
            INNER JOIN user_account a ON a.user_id = l.user_id AND a.status &lt;&gt; 'CANCELLED'
            WHERE l.moment_id = #{momentId}
            <if test="id != null">AND l.id &lt; #{id}</if>
            ORDER BY l.id DESC LIMIT #{limit}
            </script>
            """)
    List<MomentLikeView> listByMoment(@Param("momentId") long momentId, @Param("id") Long id,
                                      @Param("limit") int limit);

    /**
     * 当前用户对本页这些动态是否点过赞。用当前用户加本页 id 做交集，不扫他的全部点赞。
     *
     * @param userId    当前用户 8 位号
     * @param momentIds 动态主键
     * @return 已赞的动态主键
     */
    @Select("""
            <script>
            SELECT moment_id FROM user_moment_like
            WHERE user_id = #{userId}
              AND moment_id IN
            <foreach collection="momentIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> listLikedMomentIds(@Param("userId") String userId, @Param("momentIds") List<Long> momentIds);
}
