package com.voice.user.model;

import com.voice.user.enums.MediaResourceStatus;
import lombok.Data;

/**
 * 当前封面及关联的换图申请。只携带仍允许公开的上一张图片。
 *
 * @author scx
 */
@Data
public class RoomCoverImage {
    /** 封面资源主键。 */
    private Long resourceId;
    /** 房间当前提交的对象键。 */
    private String objectKey;
    /** 资源当前生效的审核状态。 */
    private MediaResourceStatus status;
    /** 本次提交人，运营代建及历史数据为空。 */
    private String submitter;
    /** 待审期间仍然通过的上一张公开图。 */
    private String previousKey;

    /** 连续换图时继承当前可公开的键，拒绝后不能恢复更早的图。 */
    public String publicKey() {
        return switch (status) {
            case PASSED -> objectKey;
            case REVIEWING -> previousKey;
            case REJECTED, UPLOADED -> null;
        };
    }
}
