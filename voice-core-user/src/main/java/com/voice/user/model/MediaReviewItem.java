package com.voice.user.model;

import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 等待人工复审的图片。头像、背景图、动态图和房间封面都可以进入。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class MediaReviewItem extends AbstractObject {
    /** 审核记录主键。通过和拒绝时提交这个值。 */
    private Long id;
    /** 用户看到的 8 位用户号。 */
    private String userId;
    /** 场景，AVATAR、BACKGROUND、MOMENT 或 ROOM_COVER。 */
    private String scene;
    /** 动态主键。头像和背景图为空。 */
    private Long momentId;
    /** 待公开的对象键。 */
    private String objectKey;
    /** 当前机器审核结论。 */
    private String machineStatus;
    /** 人工复核进度。 */
    private String humanStatus;
    /** 当前生效的展示状态。 */
    private String effectiveStatus;
    /** 审核记录创建时间。 */
    private LocalDateTime created;
}
