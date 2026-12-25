package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserRedDotDO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户红点。
 *
 * @author scx
 */
@Mapper
public interface UserRedDotMapper extends BaseMapper<UserRedDotDO> {
    /** 注销只清理本人的红点，不能覆盖其他用户的未读版本。 */
    @org.apache.ibatis.annotations.Delete("DELETE FROM user_red_dot WHERE user_id = #{userId}")
    void deleteByUserId(@Param("userId") String userId);

    /**
     * 最新版本加一。没有这一行时插入 latest=1、read=0。
     *
     * @param userId     8 位用户号
     * @param redDotType 红点类型
     * @param modified   更新时间
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO user_red_dot (user_id, red_dot_type, latest_version, read_version, modified)
            VALUES (#{userId}, #{redDotType}, 1, 0, #{modified})
            ON DUPLICATE KEY UPDATE latest_version = latest_version + 1, modified = #{modified}
            """)
    int bumpLatest(@Param("userId") String userId, @Param("redDotType") String redDotType,
                   @Param("modified") LocalDateTime modified);

    /**
     * 已读版本向前推进，不能超过最新版本，也不能回退。
     *
     * @param userId      8 位用户号
     * @param redDotType  红点类型
     * @param readVersion 客户端上报的已读版本
     * @param modified    更新时间
     * @return 更新行数
     */
    @Update("""
            UPDATE user_red_dot
            SET read_version = LEAST(latest_version, GREATEST(read_version, #{readVersion})),
                modified = #{modified}
            WHERE user_id = #{userId}
              AND red_dot_type = #{redDotType}
              AND #{readVersion} <= latest_version
            """)
    int markRead(@Param("userId") String userId, @Param("redDotType") String redDotType,
                 @Param("readVersion") long readVersion, @Param("modified") LocalDateTime modified);

    /**
     * 取一类红点。没有这一行时为空，视为版本 0。
     *
     * @param userId     8 位用户号
     * @param redDotType 红点类型
     * @return 红点行
     */
    @Select("""
            SELECT id, user_id, red_dot_type, latest_version, read_version, modified
            FROM user_red_dot
            WHERE user_id = #{userId} AND red_dot_type = #{redDotType}
            """)
    UserRedDotDO getByUserAndType(@Param("userId") String userId, @Param("redDotType") String redDotType);

    /**
     * 取这个账号全部红点。
     *
     * @param userId 8 位用户号
     * @return 红点行
     */
    @Select("""
            SELECT id, user_id, red_dot_type, latest_version, read_version, modified
            FROM user_red_dot
            WHERE user_id = #{userId}
            """)
    List<UserRedDotDO> listByUserId(@Param("userId") String userId);
}
