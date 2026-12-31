package com.voice.room.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.room.dataobject.RoomFollowDO;
import com.voice.room.model.RoomFollowerView;
import com.voice.room.model.RoomFollowingRow;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 房间关注边。取消关注物理删除。边存 7 位房间号。
 *
 * @author scx
 */
@Mapper
public interface RoomFollowMapper extends BaseMapper<RoomFollowDO> {
    /** 只取消该用户发起的关注，已解散房间的历史关注也一并删除。 */
    @Delete("DELETE FROM room_follow WHERE user_id = #{userId}")
    void deleteByUserId(@Param("userId") String userId);

    /**
     * 写入一条关注。调用方已确认房间有效且边不存在。
     *
     * @param userId  关注人 8 位用户号
     * @param roomNo  7 位房间号
     * @param created 关注时间
     * @return 新写入行数
     */
    @Insert("INSERT INTO room_follow (user_id, room_no, created) VALUES (#{userId}, #{roomNo}, #{created})")
    int insertEdge(@Param("userId") String userId, @Param("roomNo") String roomNo,
            @Param("created") LocalDateTime created);

    /**
     * 取消关注。没有这条关系时删除 0 行。
     *
     * @param userId 关注人 8 位用户号
     * @param roomNo 7 位房间号
     * @return 删除行数
     */
    @Delete("DELETE FROM room_follow WHERE user_id = #{userId} AND room_no = #{roomNo}")
    int deleteByPair(@Param("userId") String userId, @Param("roomNo") String roomNo);

    /**
     * 这对账号和房间是否已有关注边。
     *
     * @param userId 关注人 8 位用户号
     * @param roomNo 7 位房间号
     * @return 已关注时有行，否则为空
     */
    @Select("SELECT * FROM room_follow WHERE user_id = #{userId} AND room_no = #{roomNo} LIMIT 1")
    RoomFollowDO get(@Param("userId") String userId, @Param("roomNo") String roomNo);

    /**
     * 我关注的未解散房间，按关注时间倒序。
     *
     * @param userId  当前用户 8 位号
     * @param created 游标时间。首页为空
     * @param id      游标主键。首页为空
     * @param limit   本页条数加 1
     * @return 房间，带关注边主键和时间
     */
    @Select("""
            <script>
            SELECT r.*, f.id AS follow_id, f.created AS followed_at
            FROM room_follow f
            INNER JOIN room_info r ON r.room_no = f.room_no AND r.status = 'ACTIVE'
            WHERE f.user_id = #{userId}
            """ + RoomInfoMapper.VISIBLE + """
            <if test="created != null and id != null">
              AND (f.created &lt; #{created} OR (f.created = #{created} AND f.id &lt; #{id}))
            </if>
            ORDER BY f.created DESC, f.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<RoomFollowingRow> listFollowing(@Param("userId") String userId,
            @Param("created") LocalDateTime created,
            @Param("id") Long id,
            @Param("limit") int limit);

    /**
     * 某房间的关注人，按关注时间倒序。排除已注销。
     *
     * @param roomNo  7 位房间号
     * @param created 游标时间。首页为空
     * @param id      游标主键。首页为空
     * @param limit   本页条数加 1
     * @return 关注人
     */
    @Select("""
            <script>
            SELECT f.id AS follow_id, a.user_id, a.nickname, a.avatar_key, f.created AS followed_at
            FROM room_follow f
            INNER JOIN user_account a ON a.user_id = f.user_id AND a.status &lt;&gt; 'CANCELLED'
            WHERE f.room_no = #{roomNo}
            AND NOT EXISTS (SELECT 1 FROM user_blacklist b WHERE b.user_id=#{viewer} AND b.target_user_id=f.user_id)
            AND NOT EXISTS (SELECT 1 FROM user_blacklist b WHERE b.target_user_id=#{viewer} AND b.user_id=f.user_id)
            <if test="created != null and id != null">
              AND (f.created &lt; #{created} OR (f.created = #{created} AND f.id &lt; #{id}))
            </if>
            ORDER BY f.created DESC, f.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<RoomFollowerView> listFollowers(@Param("viewer") String viewer, @Param("roomNo") String roomNo,
            @Param("created") LocalDateTime created,
            @Param("id") Long id,
            @Param("limit") int limit);
}
