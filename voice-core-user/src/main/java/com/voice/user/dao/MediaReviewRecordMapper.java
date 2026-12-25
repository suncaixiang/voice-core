package com.voice.user.dao;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.user.enums.HumanReviewStatus;
import com.voice.user.enums.MediaChangeStatus;
import com.voice.user.dataobject.MediaReviewRecordDO;
import com.voice.user.model.MediaReviewItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * 图片审核记录。
 *
 * @author scx
 */
@Mapper
public interface MediaReviewRecordMapper extends BaseMapper<MediaReviewRecordDO> {
    /** 人工列表与实际决策接受同一组机审状态，避免列表可见却无法提交。 */
    String MACHINE_STATES = "('PENDING','PASS','REJECT','UNAVAILABLE')";

    /** 租期和失败退避共用下次可领取时间，避免长时间占用数据库连接。 */
    @Select("SELECT id FROM media_review_record WHERE machine_status='PENDING' "
            + "AND (machine_due IS NULL OR machine_due<=#{now}) ORDER BY machine_due,id LIMIT #{limit}")
    List<Long> due(@Param("now") LocalDateTime now, @Param("limit") int limit);

    /** 提交触发和补偿扫描通过同一个条件更新争抢执行权。 */
    @Update("UPDATE media_review_record SET machine_token=#{token}, machine_due=TIMESTAMPADD(SECOND,90,CAST(#{now} AS DATETIME)) "
            + "WHERE id=#{id} AND machine_status='PENDING' AND (machine_due IS NULL OR machine_due<=#{now})")
    int claim(@Param("id") long id, @Param("token") String token, @Param("now") LocalDateTime now);

    /** 锁齐审核单后按不可变的账号、动态归属排序，避免不同人工批次倒序争用同一组业务对象。 */
    @Select("""
            <script>
            SELECT r.id FROM media_review_record r
            LEFT JOIN media_change_request c ON c.review_id=r.id
            LEFT JOIN user_moment_image i ON i.resource_id=r.resource_id
            WHERE r.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY c.user_id, i.moment_id, r.resource_id, r.id
            </script>
            """)
    List<Long> orderByTarget(@Param("ids") java.util.Set<Long> ids);

    /** 人工操作及机审写回都必须在事务内读取最新记录。 */
    @Select("SELECT * FROM media_review_record WHERE id=#{id} FOR UPDATE")
    MediaReviewRecordDO lock(@Param("id") long id);

    /** 只更新机审字段，租约已被重新领取时旧结果作废。 */
    @Update("""
            UPDATE media_review_record SET machine_status=#{row.machineStatus}, machine_risk_level=#{row.machineRiskLevel},
              machine_labels=#{row.machineLabels}, machine_message=#{row.machineMessage}, machine_at=#{row.machineAt},
              machine_token=NULL, machine_due=NULL
            WHERE id=#{row.id} AND machine_status='PENDING' AND machine_token=#{token}
            """)
    int finish(@Param("row") MediaReviewRecordDO row, @Param("token") String token);

    /** 连续五次失败后留给人工处理，旧任务不能重置新的租约。 */
    @Update("""
            UPDATE media_review_record SET machine_status=CASE WHEN machine_attempts>=4 THEN 'UNAVAILABLE' ELSE 'PENDING' END,
              machine_due=CASE WHEN machine_attempts>=4 THEN NULL ELSE
                TIMESTAMPADD(SECOND,15*POWER(2,machine_attempts),CAST(#{now} AS DATETIME)) END,
              machine_token=NULL, machine_attempts=machine_attempts+1, machine_at=#{now}
            WHERE id=#{id} AND machine_token=#{token} AND machine_status='PENDING'
            """)
    int retry(@Param("id") long id, @Param("token") String token, @Param("now") LocalDateTime now);

    /** 条件更新阻止重复人工决定，保留机器结果。 */
    @Update("""
            UPDATE media_review_record SET human_status=#{humanStatus}, human_message=#{humanMessage},
              human_at=#{humanAt}, human_reviewer_id=#{humanReviewerId}
            WHERE id=#{id} AND human_status='PENDING' AND machine_status IN
            """ + MACHINE_STATES)
    int decide(MediaReviewRecordDO row);

    /**
     * 人工待审列表包含机审拒绝的图片。换图申请按审核单关联，取消后重提不串单。
     * 头像和背景图走换图申请；动态图按 resource_id 绑到帖上；房间封面排除已取消的申请，兼容无申请的历史封面。
     *
     * @param page 页码和每页条数
     * @return 当前页，含总条数
     */
    @Select("SELECT t.id, t.scene, t.object_key, t.created, t.user_id, t.moment_id, "
            + "t.machine_status, t.human_status, CASE res.status WHEN 'REVIEWING' THEN 'PENDING' ELSE res.status END AS effective_status FROM ("
            + "SELECT r.id, r.scene, r.resource_id, r.machine_status, r.human_status, r.object_key, r.created, a.user_id, CAST(NULL AS SIGNED) AS moment_id "
            + "FROM media_review_record r "
            + "JOIN media_change_request c ON c.review_id = r.id AND c.resource_id = r.resource_id "
            + "AND c.status = '" + MediaChangeStatus.REVIEWING_CODE + "' "
            + "JOIN user_account a ON a.user_id = c.user_id "
            + "WHERE r.scene IN ('AVATAR','BACKGROUND') AND r.human_status = '" + HumanReviewStatus.PENDING_CODE + "' "
            + "AND r.machine_status IN " + MACHINE_STATES + " "
            + "UNION ALL "
            + "SELECT r.id, r.scene, r.resource_id, r.machine_status, r.human_status, r.object_key, r.created, a.user_id, m.id AS moment_id "
            + "FROM media_review_record r "
            + "JOIN user_moment_image i ON i.resource_id = r.resource_id "
            + "JOIN user_moment m ON m.id = i.moment_id "
            + "JOIN user_account a ON a.user_id = m.user_id "
            + "WHERE r.human_status = '" + HumanReviewStatus.PENDING_CODE + "' "
            + "AND r.machine_status IN " + MACHINE_STATES + " "
            + "UNION ALL "
            + "SELECT r.id, r.scene, r.resource_id, r.machine_status, r.human_status, r.object_key, r.created, CAST(NULL AS CHAR(8)) AS user_id, CAST(NULL AS SIGNED) AS moment_id "
            + "FROM media_review_record r "
            + "LEFT JOIN media_change_request c ON c.review_id=r.id AND c.resource_id=r.resource_id "
            + "WHERE r.scene = 'ROOM_COVER' AND (c.id IS NULL OR c.status='REVIEWING') "
            + "AND r.human_status = '" + HumanReviewStatus.PENDING_CODE + "' "
            + "AND r.machine_status IN " + MACHINE_STATES + " "
            + ") t JOIN media_resource res ON res.id=t.resource_id ORDER BY t.id DESC")
    Page<MediaReviewItem> listPending(Page<MediaReviewItem> page);
}
