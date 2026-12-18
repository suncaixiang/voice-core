package com.voice.room.dao;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.model.RoomAdminQuery;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 语音房资料。
 *
 * @author scx
 */
@Mapper
public interface RoomInfoMapper extends BaseMapper<RoomInfoDO> {
    /** 按房间号锁定主表记录，串行执行房间变更与授权回填。 */
    @Select("SELECT * FROM room_info WHERE room_no = #{roomNo} FOR UPDATE")
    RoomInfoDO lock(@Param("roomNo") String roomNo);

    /** Redis 清理尚未完成时也禁止使用已解散房间。 */
    @Select("SELECT EXISTS(SELECT 1 FROM room_info WHERE room_no=#{roomNo} AND status='ACTIVE')")
    boolean active(@Param("roomNo") String roomNo);

    /** 只修改当前有效房间的背景对象键和更新时间。 */
    @Update("""
            UPDATE room_info SET background_key = #{backgroundKey}, modified = #{now}
            WHERE room_no = #{roomNo} AND status = 'ACTIVE'
            """)
    int setBackground(@Param("roomNo") String roomNo, @Param("backgroundKey") String backgroundKey,
                      @Param("now") LocalDateTime now);

    /** 持有房间行锁时一并更新准入方式与密码摘要。 */
    @Update("""
            UPDATE room_info SET access_type=#{access}, password_hash=#{hash}, modified=#{now}
            WHERE room_no=#{roomNo} AND status='ACTIVE'
            """)
    int changePassword(@Param("roomNo") String roomNo, @Param("access") String access,
                       @Param("hash") String hash, @Param("now") LocalDateTime now);

    /** 按重试时间取出未清理的房间，失败的房间让出队首。 */
    @Select("SELECT room_no FROM room_info WHERE close_pending=1 AND close_retry_at<=#{now} ORDER BY close_retry_at LIMIT 50")
    List<String> pendingClosures(@Param("now") LocalDateTime now);

    /** 提交回调中独立领取任务，实例中断后到期重试。 */
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.REQUIRES_NEW)
    @Update("UPDATE room_info SET close_retry_at=TIMESTAMPADD(SECOND,30,#{now}), modified=modified "
            + "WHERE room_no=#{roomNo} AND close_pending=1 AND close_retry_at<=#{now}")
    int claimClose(@Param("roomNo") String roomNo, @Param("now") LocalDateTime now);

    /** 仅在 Redis 幂等关闭成功后完成任务。 */
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.REQUIRES_NEW)
    @Update("UPDATE room_info SET close_pending=0, close_retry_at=NULL, modified=modified WHERE room_no=#{roomNo} AND close_pending=1")
    int finishClose(@Param("roomNo") String roomNo);

    /**
     * 7 位房间号是否已被使用。
     *
     * @param roomNo 7 位房间号
     * @return 数量
     */
    @Select("SELECT COUNT(*) FROM room_info WHERE room_no = #{roomNo}")
    int countByRoomNo(@Param("roomNo") String roomNo);

    /**
     * 这个房主有过几间房，含已解散。
     *
     * @param ownerUserId 房主 8 位用户号
     * @return 数量
     */
    @Select("SELECT COUNT(*) FROM room_info WHERE owner_user_id = #{ownerUserId}")
    int countByOwner(@Param("ownerUserId") String ownerUserId);

    /**
     * 这个房主当前未解散的房间数。
     *
     * @param ownerUserId 房主 8 位用户号
     * @return 数量
     */
    @Select("SELECT COUNT(*) FROM room_info WHERE owner_user_id = #{ownerUserId} AND status = 'ACTIVE'")
    int countActiveByOwner(@Param("ownerUserId") String ownerUserId);

    /**
     * 按对外房间号读取。
     *
     * @param roomNo 7 位房间号
     * @return 房间，没有时为空
     */
    @Select("SELECT * FROM room_info WHERE room_no = #{roomNo} LIMIT 1")
    RoomInfoDO getByRoomNo(@Param("roomNo") String roomNo);

    /**
     * 房主改国家后，同步其下所有房间。
     *
     * @param ownerUserId 房主 8 位用户号
     * @param countryCode 国家 ISO alpha2
     * @param modified    更新时间，GMT+3
     * @return 更新行数
     */
    @Update("UPDATE room_info SET country_code = #{countryCode}, modified = #{modified} WHERE owner_user_id = #{ownerUserId}")
    int updateCountryByOwner(@Param("ownerUserId") String ownerUserId, @Param("countryCode") String countryCode,
            @Param("modified") LocalDateTime modified);

    /**
     * 解散一间仍有效的房间。
     *
     * @param roomNo      7 位房间号
     * @param dissolvedAt 解散时间，GMT+3
     * @return 更新行数
     */
    @Update("""
            UPDATE room_info
            SET status = 'DISSOLVED', close_pending = 1, close_retry_at = #{dissolvedAt}, dissolved_at = #{dissolvedAt}, modified = #{dissolvedAt}
            WHERE room_no = #{roomNo} AND status = 'ACTIVE'
            """)
    int dissolve(@Param("roomNo") String roomNo, @Param("dissolvedAt") LocalDateTime dissolvedAt);

    /**
     * 先按房间所属国家筛选未解散的房间，再按创建顺序倒序取一页。
     *
     * @param countryCode 国家二位代码。空表示全部国家
     * @param id          上一页最后一条主键。首页为空
     * @param limit       本页条数加 1
     * @return 房间
     */
    @Select("""
            <script>
            SELECT * FROM room_info
            WHERE status = 'ACTIVE'
            <if test="countryCode != null">
              AND country_code = #{countryCode}
            </if>
            <if test="id != null">
              AND id &lt; #{id}
            </if>
            ORDER BY id DESC
            LIMIT #{limit}
            </script>
            """)
    List<RoomInfoDO> listBeforeId(@Param("countryCode") String countryCode, @Param("id") Long id,
            @Param("limit") int limit);

    /** 在线房间按非空房间号集合批量复核，解散提交后即使 Redis 未清理也不展示。 */
    @Select("""
            <script>
            SELECT * FROM room_info
            WHERE status = 'ACTIVE' AND room_no IN
            <foreach collection="roomNos" item="roomNo" open="(" separator="," close=")">#{roomNo}</foreach>
            </script>
            """)
    List<RoomInfoDO> listActiveByRoomNos(@Param("roomNos") List<String> roomNos);

    /**
     * 后台分页。可按房主和状态筛。
     *
     * @param page  页码和每页条数
     * @param query 筛选
     * @return 当前页
     */
    @Select("""
            <script>
            SELECT * FROM room_info
            <where>
              <if test="query.ownerUserId != null and query.ownerUserId != ''">
                AND owner_user_id = #{query.ownerUserId}
              </if>
              <if test="query.status != null and query.status != ''">
                AND status = #{query.status}
              </if>
            </where>
            ORDER BY id DESC
            </script>
            """)
    Page<RoomInfoDO> page(Page<RoomInfoDO> page, @Param("query") RoomAdminQuery query);
}
