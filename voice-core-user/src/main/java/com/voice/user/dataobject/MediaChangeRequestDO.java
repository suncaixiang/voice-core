package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.enums.MediaChangeStatus;

import java.time.LocalDateTime;

/**
 * 头像、个人背景和房间封面的变更申请，对应 voice.media_change_request。
 *
 * @author scx
 */
@Data
@TableName("media_change_request")
public class MediaChangeRequestDO {
    /** 仅组装已领取资源的审核绑定，个人和房间分别确定本次提交人及原公开图。 */
    public static MediaChangeRequestDO pending(String userId, ImageScene scene, MediaResourceDO resource,
                                               String previousKey, long reviewId) {
        var row = new MediaChangeRequestDO();
        row.setUserId(userId);
        row.setScene(scene.name());
        row.setResourceId(resource.getId());
        row.setReviewId(reviewId);
        row.setObjectKey(resource.getObjectKey());
        row.setPreviousKey(previousKey);
        row.setStatus(MediaChangeStatus.REVIEWING.name());
        return row;
    }

    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 实际提交人，运营代建房间时为空。 */
    private String userId;
    /** 场景名。 */
    private String scene;
    /** 新图片资源。 */
    private Long resourceId;
    /** 唯一对应本次提交的审核单，不能仅按图片资源关联。 */
    private Long reviewId;
    /** 新对象键。 */
    private String objectKey;
    /** 提交时已公开的对象键。 */
    private String previousKey;
    /** 变更状态。 */
    private String status;
    /** 提交时间。 */
    private LocalDateTime created;
    /** 更新时间。 */
    private LocalDateTime modified;
}
