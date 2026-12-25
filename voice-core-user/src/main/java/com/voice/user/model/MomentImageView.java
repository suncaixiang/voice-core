package com.voice.user.model;

import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 动态里的一张图。待审和拒绝位已经换成默认动态图对象键。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class MomentImageView extends AbstractObject {
    /** 顺序，从 0 开始。 */
    private Integer sort;
    /** 展示用对象键。整帖待审时作者预览原图，完成后拒绝位为默认图。 */
    private String objectKey;
    /** PENDING、PASSED、REJECTED。 */
    private String status;
}
