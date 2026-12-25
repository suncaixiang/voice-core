package com.voice.room.dataobject;

import com.voice.room.enums.RoomDissolveReviewStatus;
import lombok.Data;
import lombok.ToString;
import java.time.LocalDateTime;

/**
 * 房主每次提交的独立解散申请，拒绝后保留原记录。
 *
 * @author scx
 */
@Data
@ToString(onlyExplicitlyIncluded = true)
public class RoomDissolveRequestDO {
    /** 申请编号。 */
    private Long id;
    /** 七位房间号。 */
    private String roomNo;
    /** 申请时房主用户号。 */
    private String applicantUserId;
    /** 审核状态。 */
    private RoomDissolveReviewStatus reviewStatus;
    /** 到期时间，UTC+3。 */
    private LocalDateTime expireTime;
    /** 运营处理人员主键，系统处理时为空。 */
    private Long reviewerId;
    /** 审核及解散处理备注。 */
    private String reviewRemark;
    /** 处理完成时间，UTC+3。 */
    private LocalDateTime reviewedAt;
    /** 申请时间，UTC+3。 */
    private LocalDateTime created;
    /** 更新时间，UTC+3。 */
    private LocalDateTime modified;
}
