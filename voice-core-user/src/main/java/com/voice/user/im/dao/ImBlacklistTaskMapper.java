package com.voice.user.im.dao;

import com.voice.user.im.model.ImBlacklistTask;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 每对已注册账号最多一个声网黑名单同步任务。
 *
 * @author scx
 */
@Mapper
public interface ImBlacklistTaskMapper {
    /** 锁定注册结果，避免两边同时完成注册时都误以为对方尚未注册。 */
    @Select("""
            SELECT i.user_id FROM user_im_account i JOIN user_account a ON a.user_id=i.user_id
            WHERE i.user_id IN (#{low},#{high}) AND i.register_status='REGISTERED' AND a.account_type='REGULAR'
            AND a.status<>'CANCELLED' ORDER BY i.user_id FOR UPDATE
            """)
    List<String> registered(@Param("low") String low, @Param("high") String high);

    /** 旧任务可能正在调用远端，替换时必须生成新主键。 */
    @Insert("""
            REPLACE INTO user_im_blacklist_task(lower_user_id,higher_user_id,retry_at)
            VALUES (#{low},#{high},#{now})
            """)
    void replace(@Param("low") String low, @Param("high") String high, @Param("now") LocalDateTime now);

    /** 持有该用户对的分布式锁后才查询最新任务。 */
    @Select("SELECT * FROM user_im_blacklist_task WHERE lower_user_id=#{low} AND higher_user_id=#{high}")
    ImBlacklistTask current(@Param("low") String low, @Param("high") String high);

    /** 定时扫描按执行时间取一批。 */
    @Select("SELECT * FROM user_im_blacklist_task WHERE retry_at<=#{now} ORDER BY retry_at,id LIMIT #{limit}")
    List<ImBlacklistTask> due(@Param("now") LocalDateTime now, @Param("limit") int limit);

    /** 两侧都完成后仅结束当前版本。 */
    @Delete("DELETE FROM user_im_blacklist_task WHERE id=#{id}")
    void complete(@Param("id") long id);

    /** 单个用户对失败不堵塞其余到期任务。 */
    @Update("UPDATE user_im_blacklist_task SET retry_at=#{retry} WHERE id=#{id}")
    void delay(@Param("id") long id, @Param("retry") LocalDateTime retry);

    /** 注销删除双方相关任务，远端账号由原注销流程删除。 */
    @Delete("DELETE FROM user_im_blacklist_task WHERE lower_user_id=#{user} OR higher_user_id=#{user}")
    void clear(@Param("user") String user);
}
