package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.enums.MediaChangeStatus;
import com.voice.user.dataobject.MediaChangeRequestDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * App 用户的头像和背景图变更。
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

    /** 账号及申请已锁定，只变更申请状态，避免把旧记录的时间与其他列写回。 */
    @org.apache.ibatis.annotations.Update("UPDATE media_change_request SET status=#{status} WHERE id=#{id} AND status='REVIEWING'")
    int finish(MediaChangeRequestDO row);

    /** 根据不可变的审核单绑定定位账号，后续统一按账号、申请、资源的顺序加锁。 */
    @Select("SELECT user_id FROM media_change_request WHERE review_id = #{reviewId}")
    String findUserId(@Param("reviewId") long reviewId);

    /** 账号加锁后读取最新申请，旧审核单不得匹配取消后重提的同一资源。 */
    @Select("SELECT * FROM media_change_request WHERE review_id = #{reviewId} "
            + "AND resource_id = #{resourceId} AND status = '" + MediaChangeStatus.REVIEWING_CODE + "' FOR UPDATE")
    MediaChangeRequestDO lockReviewing(@Param("reviewId") long reviewId, @Param("resourceId") long resourceId);
}
