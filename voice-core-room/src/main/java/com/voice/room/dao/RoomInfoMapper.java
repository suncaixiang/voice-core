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
    /** 房间列表按当前用户过滤，个人拉黑只看房主发起的方向。 */
    String VISIBLE = """
            AND NOT EXISTS (SELECT 1 FROM room_blacklist rb WHERE rb.room_no=r.room_no AND rb.user_id=#{userId})
            AND NOT EXISTS (SELECT 1 FROM user_blacklist ub WHERE ub.user_id=r.owner_user_id AND ub.target_user_id=#{userId})
            """;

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

    /** 工作线程和扫描任务独立领取，实例中断后到期重试。 */
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.REQUIRES_NEW)
    @Update("UPDATE room_info SET close_retry_at=TIMESTAMPADD(SECOND,30,#{now}) "
            + "WHERE room_no=#{roomNo} AND close_pending=1 AND close_retry_at<=#{now}")
    int claimClose(@Param("roomNo") String roomNo, @Param("now") LocalDateTime now);

    /** 仅在 Redis 幂等关闭成功后完成任务。 */
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.REQUIRES_NEW)
    @Update("UPDATE room_info SET close_pending=0, close_retry_at=NULL WHERE room_no=#{roomNo} AND close_pending=1")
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
    @Select("SELECT COUNT(*) FROM room_info WHERE owner_user_id = #{ownerUserId} FOR UPDATE")
    int countByOwner(@Param("ownerUserId") String ownerUserId);

    /**
     * 这个房主当前未解散的房间数。
     *
     * @param ownerUserId 房主 8 位用户号
     * @return 数量
     */
    @Select("SELECT COUNT(*) FROM room_info WHERE owner_user_id = #{ownerUserId} AND status = 'ACTIVE' FOR UPDATE")
    int countActiveByOwner(@Param("ownerUserId") String ownerUserId);

    /** 有效房间优先于已解散的历史记录，一次读取区分从未建房和已解散。 */
    @Select("""
            SELECT * FROM room_info WHERE owner_user_id = #{ownerUserId}
            ORDER BY CASE WHEN status = 'ACTIVE' THEN 0 ELSE 1 END, id DESC LIMIT 1
            """)
    RoomInfoDO getByOwner(@Param("ownerUserId") String ownerUserId);

    /** 个人主页 Track 回退到房主当前的有效房间，含运营代建的房间。 */
    @Select("SELECT room_no FROM room_info WHERE owner_user_id = #{userId} AND status = 'ACTIVE' LIMIT 1")
    String getActiveRoomNoByOwner(@Param("userId") String userId);

    /**
     * 按对外房间号读取。
     *
     * @param roomNo 7 位房间号
     * @return 房间，没有时为空
     */
    @Select("SELECT * FROM room_info WHERE room_no = #{roomNo} LIMIT 1")
    RoomInfoDO getByRoomNo(@Param("roomNo") String roomNo);

    /**
     * 房主改国家后，只同步已锁定的有效房间。
     *
     * @param ownerUserId 房主 8 位用户号
     * @param countryCode 国家 ISO alpha2
     * @return 更新行数
     */
    @Update("UPDATE room_info SET country_code=#{countryCode} WHERE owner_user_id=#{ownerUserId} AND status='ACTIVE'")
    int updateCountryByOwner(@Param("ownerUserId") String ownerUserId, @Param("countryCode") String countryCode);

    /**
     * 解散一间仍有效的房间。
     *
     * @param roomNo      7 位房间号
     * @param dissolvedAt 解散时间，GMT+3
     * @return 更新行数
     */
    @Update("""
            UPDATE room_info
            SET status = 'DISSOLVED', close_pending = 1, close_retry_at = #{dissolvedAt}, dissolved_at = #{dissolvedAt}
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
            SELECT r.* FROM room_info r
            WHERE status = 'ACTIVE'
            """ + VISIBLE + """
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
    List<RoomInfoDO> listBeforeId(@Param("userId") String viewer, @Param("countryCode") String countryCode, @Param("id") Long id,
            @Param("limit") int limit);

    /** 在线房间按非空房间号集合批量复核，解散提交后即使 Redis 未清理也不展示。 */
    @Select("""
            <script>
            SELECT r.* FROM room_info r
            WHERE status = 'ACTIVE'
            """ + VISIBLE + """
            AND room_no IN
            <foreach collection="roomNos" item="roomNo" open="(" separator="," close=")">#{roomNo}</foreach>
            </script>
            """)
    List<RoomInfoDO> listActiveByRoomNos(@Param("userId") String viewer, @Param("roomNos") List<String> roomNos);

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

    /** 按锁定时的更新时间全量保存资料，允许清空简介、公告。修改时间由数据库自动更新。 */
    @Update("UPDATE room_info SET room_name=#{roomName},cover_key=#{coverKey},introduction=#{introduction},"
            + "announcement=#{announcement} "
            + "WHERE room_no=#{roomNo} AND status='ACTIVE' AND modified=#{modified}")
    int updateInfo(RoomInfoDO row);

    /** 封面资源独占，按当前键直接锁房间。旧单不能用提交人反查房间。 */
    @Select("SELECT room_no FROM room_info WHERE cover_key=#{key} AND status='ACTIVE' FOR UPDATE")
    String lockByCover(@Param("key") String key);

    /** 旧图被撤回时只锁当前仍在待审、且实际回退到这张图的房间。 */
    @Select("""
            SELECT room_no FROM room_info
            WHERE status='ACTIVE' AND cover_key IN (
                SELECT c.object_key FROM media_change_request c
                JOIN media_resource m ON m.id=c.resource_id AND m.status='REVIEWING'
                WHERE c.previous_key=#{key} AND c.scene='ROOM_COVER' AND c.status='REVIEWING'
            ) FOR UPDATE
            """)
    String lockByPreviousCover(@Param("key") String key);

    /** 同步国家前锁定该房主的房间，保留变更前的值。 */
    @Select("SELECT * FROM room_info WHERE owner_user_id=#{userId} AND status='ACTIVE' ORDER BY id FOR UPDATE")
    List<RoomInfoDO> activeByOwner(String userId);

    /** 只更新麦位数量。 */
    @Update("UPDATE room_info SET seat_count=#{value},modified=CURRENT_TIMESTAMP WHERE room_no=#{room} AND status='ACTIVE'")
    int updateSeatCount(@Param("room") String room, @Param("value") int value);

    /** 只更新上麦方式。 */
    @Update("UPDATE room_info SET seat_mode=#{value},modified=CURRENT_TIMESTAMP WHERE room_no=#{room} AND status='ACTIVE'")
    int updateSeatMode(@Param("room") String room, @Param("value") String value);

    /** 只更新排麦方式。 */
    @Update("UPDATE room_info SET queue_mode=#{value},modified=CURRENT_TIMESTAMP WHERE room_no=#{room} AND status='ACTIVE'")
    int updateQueueMode(@Param("room") String room, @Param("value") String value);

}
