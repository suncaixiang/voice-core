package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.user.dataobject.UserReportDO;
import com.voice.user.model.AdminReportQuery;
import com.voice.user.model.command.HandleReportCommand;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.time.LocalDateTime;

/**
 * 按举报人和原因查询举报，仅允许完成待处理的记录。
 *
 * @author scx
 */
@Mapper
public interface UserReportMapper extends BaseMapper<UserReportDO> {
    /** 先处理较早提交的记录，不在分页时加载快照、附件和内部备注。 */
    @Select("""
            <script>
            SELECT id, reporter_user_id, target_user_id, source, target_id, reason_type,
                   details, status, handler_id, handled_at, created
            FROM user_report
            <where>
                <if test="query.reporterUserId != null">AND reporter_user_id = #{query.reporterUserId}</if>
                <if test="query.reasonType != null">AND reason_type = #{query.reasonType}</if>
            </where>
            ORDER BY created, id
            </script>
            """)
    Page<UserReportDO> page(Page<UserReportDO> page, @Param("query") AdminReportQuery query);

    /** 按编号和待处理状态一次写入处理结果，避免多个客服互相覆盖。 */
    @Update("""
            UPDATE user_report
            SET status = 'COMPLETED', handler_id = #{command.handlerId},
                handled_at = #{time}, handle_remark = #{command.remark}
            WHERE id = #{command.id} AND status = 'PENDING'
            """)
    int handle(@Param("command") HandleReportCommand command, @Param("time") LocalDateTime time);
}
