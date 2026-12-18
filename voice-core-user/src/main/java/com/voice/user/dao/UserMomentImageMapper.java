package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserMomentImageDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 动态图片。
 *
 * @author scx
 */
@Mapper
public interface UserMomentImageMapper extends BaseMapper<UserMomentImageDO> {
    /**
     * 按资源取已绑定的动态图。一张图只能绑一条动态。
     *
     * @param resourceId 图片资源主键
     * @return 绑定记录，没有时为空
     */
    @Select("SELECT * FROM user_moment_image WHERE resource_id = #{resourceId} LIMIT 1")
    UserMomentImageDO findByResourceId(@Param("resourceId") long resourceId);

    /** 锁定读取当前结论，避免事务快照遗漏刚提交的其他图片审核。 */
    @Select("SELECT status FROM user_moment_image WHERE moment_id = #{momentId} FOR UPDATE")
    List<String> lockReviewStatuses(@Param("momentId") long momentId);

    /**
     * 一条动态的图片，按顺序。
     *
     * @param momentId 动态主键
     * @return 图片
     */
    @Select("SELECT * FROM user_moment_image WHERE moment_id = #{momentId} ORDER BY sort")
    List<UserMomentImageDO> listByMomentId(@Param("momentId") long momentId);

    /**
     * 多条动态的图片，按动态和顺序。
     *
     * @param momentIds 动态主键
     * @return 图片
     */
    @Select("""
            <script>
            SELECT * FROM user_moment_image
            WHERE moment_id IN
            <foreach collection="momentIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY moment_id, sort
            </script>
            """)
    List<UserMomentImageDO> listByMomentIds(@Param("momentIds") List<Long> momentIds);

    /**
     * 人工可覆盖机审，结论相同时跳过重复更新。
     *
     * @param resourceId 图片资源主键
     * @param status     PASSED 或 REJECTED
     * @param modified   更新时间
     * @return 更新行数
     */
    @Update("UPDATE user_moment_image SET status = #{status}, modified = #{modified} "
            + "WHERE resource_id = #{resourceId} AND status <> #{status}")
    int completeByResourceId(@Param("resourceId") long resourceId, @Param("status") String status,
                             @Param("modified") LocalDateTime modified);
}
