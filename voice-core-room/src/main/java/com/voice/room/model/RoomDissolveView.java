package com.voice.room.model;

import com.voice.common.bean.AbstractObject;
import com.voice.room.enums.RoomDissolveReviewStatus;
import java.time.LocalDateTime;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * 运营解散申请列表，房间名称来自关联房间资料。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
@ToString(onlyExplicitlyIncluded = true)
public class RoomDissolveView extends AbstractObject {
    /** 申请编号。 */
    private Long id;
    /** 七位房间号。 */
    private String roomNo;
    /** 房间名称。 */
    private String roomName;
    /** 申请人用户号。 */
    private String applicantUserId;
    /** 审核状态。 */
    private RoomDissolveReviewStatus reviewStatus;
    /** 申请到期时间，UTC+3。 */
    private LocalDateTime expireTime;
    /** 运营处理人员主键。 */
    private Long reviewerId;
    /** 审核及解散处理备注。 */
    private String reviewRemark;
    /** 处理完成时间，UTC+3。 */
    private LocalDateTime reviewedAt;
    /** 申请时间，UTC+3。 */
    private LocalDateTime created;
}
