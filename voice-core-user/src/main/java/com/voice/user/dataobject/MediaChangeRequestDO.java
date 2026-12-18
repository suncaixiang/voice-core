package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * App 用户更换头像或背景图，对应 voice.media_change_request。
 *
 * @author scx
 */
@Data
@TableName("media_change_request")
public class MediaChangeRequestDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** App 用户 8 位号。 */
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
