package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.enums.MediaChangeStatus;
import com.voice.user.model.ProfileImageRow;
import com.voice.user.dataobject.MediaChangeRequestDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 头像、个人背景和房间封面变更。个人按用户和场景关联，封面按独占资源关联。
 *
 * @author scx
 */
@Mapper
public interface MediaChangeRequestMapper extends BaseMapper<MediaChangeRequestDO> {
    /**
     * 这个用户在该场景下尚未完成的变更。取最新一条。
     *
     * @param userId 8 位用户号
     * @param scene  场景名
     * @return 审核中的变更，没有时为空
     */
    @Select("SELECT * FROM media_change_request "
            + "WHERE user_id = #{userId} AND scene = #{scene} "
            + "AND status = '" + MediaChangeStatus.REVIEWING_CODE + "' "
            + "ORDER BY id DESC LIMIT 1 FOR UPDATE")
    MediaChangeRequestDO findReviewing(@Param("userId") String userId, @Param("scene") String scene);

    /**
     * 这个用户在该场景下尚未完成的全部变更。
     *
     * @param userId 8 位用户号
     * @param scene  场景名
     * @return 审核中的变更
     */
    @Select("SELECT * FROM media_change_request "
            + "WHERE user_id = #{userId} AND scene = #{scene} "
            + "AND status = '" + MediaChangeStatus.REVIEWING_CODE + "' FOR UPDATE")
    List<MediaChangeRequestDO> listReviewing(@Param("userId") String userId, @Param("scene") String scene);

    /** 一次读取本人头像与背景最后提交的资源。先取最新编号再排除取消，清图不能露出上一条申请。 */
    @Select("""
            SELECT c.scene, c.object_key, r.status AS resource_status
            FROM media_change_request c
            JOIN media_resource r ON r.id=c.resource_id AND r.scene=c.scene AND r.object_key=c.object_key
            WHERE c.user_id=#{userId} AND c.status!='CANCELLED' AND c.id IN (
                SELECT MAX(id) FROM media_change_request WHERE user_id=#{userId}
                  AND scene IN ('AVATAR','BACKGROUND') GROUP BY scene
            )
            """)
    List<ProfileImageRow> currentImages(@Param("userId") String userId);

    /** 账号锁内取该场景最后一条申请，包括已定案或已撤销的记录，防止旧申请重新生效。 */
    @Select("SELECT id FROM media_change_request WHERE user_id=#{userId} AND scene=#{scene} ORDER BY id DESC LIMIT 1 FOR UPDATE")
    Long latestId(@Param("userId") String userId, @Param("scene") String scene);

    /** 主动清图时终止最后一次展示关联，人工审核原始结论仍保留在审核记录。 */
    @org.apache.ibatis.annotations.Update("UPDATE media_change_request SET status='CANCELLED' WHERE id=#{id} AND status IN ('PASSED','REJECTED')")
    void clearFinished(@Param("id") long id);

    /** 账号及申请已锁定，只变更申请状态，避免把旧记录的时间与其他列写回。 */
    @org.apache.ibatis.annotations.Update("UPDATE media_change_request SET status=#{status} WHERE id=#{id} AND status='REVIEWING'")
    int finish(MediaChangeRequestDO row);

    /** 房间换图只取消当前房间被替换的待审资源，同一提交人在其他房间的申请不受影响。 */
    @org.apache.ibatis.annotations.Update("""
            UPDATE media_change_request SET status='CANCELLED'
            WHERE resource_id=#{resourceId} AND scene='ROOM_COVER' AND status='REVIEWING'
            """)
    void cancelCover(@Param("resourceId") long resourceId);

    /** 封面按审核单核对绑定，保留已取消状态以区分被替换的图和历史无申请封面。 */
    @Select("""
            SELECT * FROM media_change_request WHERE review_id=#{reviewId} AND resource_id=#{resourceId}
              AND scene='ROOM_COVER' FOR UPDATE
            """)
    MediaChangeRequestDO lockCover(@Param("reviewId") long reviewId, @Param("resourceId") long resourceId);

    /** 根据不可变的审核单绑定定位账号，后续统一按账号、申请、资源的顺序加锁。 */
    @Select("SELECT user_id FROM media_change_request WHERE review_id = #{reviewId}")
    String findUserId(@Param("reviewId") long reviewId);

    /** 账号加锁后读取最新申请，旧审核单不得匹配取消后重提的同一资源。 */
    @Select("SELECT * FROM media_change_request WHERE review_id = #{reviewId} "
            + "AND resource_id = #{resourceId} AND status = '" + MediaChangeStatus.REVIEWING_CODE + "' FOR UPDATE")
    MediaChangeRequestDO lockReviewing(@Param("reviewId") long reviewId, @Param("resourceId") long resourceId);
}
