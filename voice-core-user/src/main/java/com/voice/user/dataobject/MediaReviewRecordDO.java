package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 资源审核记录，对应 voice.media_review_record。机器初审完成后仍等待人工复审。
 *
 * @author scx
 */
@Data
@TableName("media_review_record")
public class MediaReviewRecordDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** media_resource.id。 */
    private Long resourceId;
    /** 资源场景。 */
    private String scene;
    /** 对象键。 */
    private String objectKey;
    /** 机器初审状态。 */
    private String machineStatus;
    /** 机器风险等级。 */
    private String machineRiskLevel;
    /** 机器命中标签。 */
    private String machineLabels;
    /** 机器审核说明。 */
    private String machineMessage;
    /** 机器审核时间。 */
    private LocalDateTime machineAt;
    /** 人工复审状态。 */
    private String humanStatus;
    /** 人工复审人。 */
    private Long humanReviewerId;
    /** 人工审核说明。 */
    private String humanMessage;
    /** 人工审核时间。 */
    private LocalDateTime humanAt;
    /** 创建时间。 */
    private LocalDateTime created;
    /** 更新时间。 */
    private LocalDateTime modified;
}
