package com.voice.room.dao;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.room.dataobject.RoomDissolveRequestDO;
import com.voice.room.model.RoomDissolveQuery;
import com.voice.room.model.RoomDissolveView;
import com.voice.room.model.command.RoomDissolveReviewCommand;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 解散申请读写，统一使用数据库时间划分人工审核与自动通过的边界。
 *
 * @author scx
 */
@Mapper
public interface RoomDissolveRequestMapper {
    /** 房主注销时结束待审申请。已经完成的审核保留原结果。 */
    @Update("""
            UPDATE room_dissolve_request SET review_status = 'OWNER_CANCELLED', reviewer_id = NULL,
                review_remark = #{remark}, reviewed_at = CURRENT_TIMESTAMP
            WHERE room_no = #{roomNo} AND review_status = 'PENDING'
            """)
    void ownerCancelled(@Param("roomNo") String roomNo, @Param("remark") String remark);

    /** 创建时间和截止时间取自同一条语句，避免节点间时钟偏差。 */
    @Insert("""
            INSERT INTO room_dissolve_request (room_no, applicant_user_id, expire_time)
            VALUES (#{roomNo}, #{applicantUserId}, TIMESTAMPADD(HOUR, 48, CURRENT_TIMESTAMP))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    void insert(RoomDissolveRequestDO request);

    /** 房主查看详情只需最近申请的状态和到期时间。 */
    @Select("""
            SELECT review_status, expire_time FROM room_dissolve_request
            WHERE room_no = #{roomNo} ORDER BY id DESC LIMIT 1
            """)
    RoomDissolveRequestDO latest(@Param("roomNo") String roomNo);

    /** 同一房间的申请写入已由主表行锁串行化，查询空结果时无需再加间隙锁。 */
    @Select("""
            SELECT id FROM room_dissolve_request WHERE room_no = #{roomNo} AND review_status = 'PENDING'
            ORDER BY id DESC LIMIT 1
            """)
    Long pendingId(@Param("roomNo") String roomNo);

    /** 只读取申请所属的房间号，审核时仍按房间、申请的顺序加锁。 */
    @Select("SELECT room_no FROM room_dissolve_request WHERE id = #{id}")
    String roomNo(@Param("id") long id);

    /** 后台按房间号和状态筛选，优先处理较早到期的申请。 */
    @Select("""
            <script>
            SELECT d.id, d.room_no, r.room_name, d.applicant_user_id, d.review_status,
                   d.expire_time, d.reviewer_id, d.review_remark, d.reviewed_at, d.created
            FROM room_dissolve_request d JOIN room_info r ON r.room_no = d.room_no
            <where>
              <if test="query.roomNo != null">AND d.room_no = #{query.roomNo}</if>
              <if test="query.reviewStatus != null">AND d.review_status = #{query.reviewStatus}</if>
            </where>
            ORDER BY d.expire_time, d.id
            </script>
            """)
    Page<RoomDissolveView> page(Page<RoomDissolveView> page, @Param("query") RoomDissolveQuery query);

    /** 人工通过和拒绝共用条件更新，到期后即使任务尚未运行也不能拒绝。 */
    @Update("""
            UPDATE room_dissolve_request
            SET review_status = #{command.reviewStatus}, reviewer_id = #{command.reviewerId},
                review_remark = #{command.reviewRemark}, reviewed_at = CURRENT_TIMESTAMP
            WHERE id = #{command.id} AND review_status = 'PENDING' AND expire_time > CURRENT_TIMESTAMP
            """)
    int review(@Param("command") RoomDissolveReviewCommand command);

    /** 只选取本轮需要处理的申请，不在批量扫描时加锁。 */
    @Select("""
            SELECT id, room_no FROM room_dissolve_request
            WHERE review_status = 'PENDING' AND expire_time <= CURRENT_TIMESTAMP
            ORDER BY expire_time, id LIMIT 50
            """)
    List<RoomDissolveRequestDO> due();

    /** 多个节点扫描到同一条记录时，仅一个事务可以自动通过。 */
    @Update("""
            UPDATE room_dissolve_request
            SET review_status = 'AUTO_APPROVED', review_remark = #{remark}, reviewed_at = CURRENT_TIMESTAMP
            WHERE id = #{id} AND review_status = 'PENDING' AND expire_time <= CURRENT_TIMESTAMP
            """)
    int autoApprove(@Param("id") long id, @Param("remark") String remark);

    /** 运营直接解散时同步结束待审申请，不修改已经拒绝的记录。 */
    @Update("""
            UPDATE room_dissolve_request
            SET review_status = 'ADMIN_DISSOLVED', reviewer_id = #{adminId},
                review_remark = #{remark}, reviewed_at = CURRENT_TIMESTAMP
            WHERE id = #{id} AND review_status = 'PENDING'
            """)
    int adminDissolve(@Param("id") long id, @Param("adminId") long adminId, @Param("remark") String remark);
}
