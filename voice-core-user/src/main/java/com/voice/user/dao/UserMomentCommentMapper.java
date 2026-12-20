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

    /** 回复时按根、目标顺序读取最新记录，与删除互斥。 */
    @Select("SELECT * FROM user_moment_comment WHERE id=#{id} AND moment_id=#{momentId} FOR SHARE")
    UserMomentCommentDO share(@Param("momentId") long momentId, @Param("id") long id);

    /** 条件更新取得目标排他锁，返回值仅表示目标本身是否首次删除。 */
    @Update("""
            UPDATE user_moment_comment SET status='DELETED',deleted_at=#{time},delete_role=#{role},deleted_by_id=#{operator}
            WHERE moment_id=#{momentId} AND id=#{id} AND status='NORMAL'
            """)
    int markDeleted(@Param("momentId") long momentId, @Param("id") long id, @Param("time") LocalDateTime time,
                    @Param("role") String role, @Param("operator") String operator);

    /** 已持有根评论写锁，按挂载关系一次删除所有仍可见的回复。 */
    @Update("""
            UPDATE user_moment_comment SET status='DELETED',deleted_at=#{time},delete_role=#{role},deleted_by_id=#{operator}
            WHERE moment_id=#{momentId} AND parent_id=#{parentId} AND status='NORMAL'
            """)
    int deleteReplies(@Param("momentId") long momentId, @Param("parentId") long parentId,
                      @Param("time") LocalDateTime time, @Param("role") String role, @Param("operator") String operator);
}
