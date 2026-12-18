package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.enums.MomentCommentStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 动态评论。
 *
 * @author scx
 */
@Mapper
public interface UserMomentCommentMapper extends BaseMapper<UserMomentCommentDO> {
    /**
     * App 评论列表。只看未删除。按主键倒序。多取一条用来判断有没有下一页。
     *
     * @param momentId 动态主键
     * @param id       上一页最后一条主键。首页为空
     * @param limit    本页条数加 1
     * @return 评论
     */
    @Select("<script>SELECT * FROM user_moment_comment "
            + "WHERE moment_id = #{momentId} AND status = '" + MomentCommentStatus.NORMAL_CODE + "' "
            + "<if test=\"id != null\">AND id &lt; #{id}</if> "
            + "ORDER BY id DESC LIMIT #{limit}</script>")
    List<UserMomentCommentDO> listByMoment(@Param("momentId") long momentId, @Param("id") Long id,
            @Param("limit") int limit);

    /**
     * 这些一级评论下挂着的回复。回复不再嵌套，不会再有更深的子节点。
     *
     * @param momentId  动态主键
     * @param parentIds 一级评论主键
     * @return 挂在这些一级评论下的回复
     */
    @Select("""
            <script>
            SELECT * FROM user_moment_comment
            WHERE moment_id = #{momentId}
              AND parent_id IN
            <foreach collection="parentIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<UserMomentCommentDO> listByParents(@Param("momentId") long momentId, @Param("parentIds") List<Long> parentIds);

    /**
     * 把这些仍正常的评论写成已删除。已经删除的行不改。
     *
     * @param ids         评论主键
     * @param deletedAt   删除时间
     * @param deleteRole  删评角色
     * @param deletedById 删除人主键
     * @param modified    更新时间
     * @return 实际新删条数
     */
    @Update("<script>UPDATE user_moment_comment "
            + "SET status = '" + MomentCommentStatus.DELETED_CODE + "', "
            + "deleted_at = #{deletedAt}, delete_role = #{deleteRole}, "
            + "deleted_by_id = #{deletedById}, modified = #{modified} "
            + "WHERE status = '" + MomentCommentStatus.NORMAL_CODE + "' AND id IN "
            + "<foreach collection=\"ids\" item=\"id\" open=\"(\" separator=\",\" close=\")\">#{id}</foreach>"
            + "</script>")
    int markDeleted(@Param("ids") List<Long> ids, @Param("deletedAt") LocalDateTime deletedAt,
                    @Param("deleteRole") String deleteRole, @Param("deletedById") String deletedById,
                    @Param("modified") LocalDateTime modified);
}
