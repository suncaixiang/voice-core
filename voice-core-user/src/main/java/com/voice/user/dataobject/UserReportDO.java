package com.voice.user.dataobject;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import com.voice.common.bean.AbstractObject;
import com.voice.user.enums.ReportSource;
import com.voice.user.enums.ReportReasonType;
import com.voice.user.enums.ReportStatus;
import java.time.LocalDateTime;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.IdType;

/**
 * 举报主表，证据与快照在同一行持久化。
 *
 * @author scx
 */
@TableName("user_report")
@Data
@EqualsAndHashCode(callSuper = false)
@ToString(onlyExplicitlyIncluded = true)
public class UserReportDO extends AbstractObject {
    /** 举报编号。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 举报人用户号。 */
    private String reporterUserId;
    /** 被举报用户号，房间举报为空。 */
    private String targetUserId;
    /** 举报入口。 */
    private ReportSource source;
    /** 对象业务编号，消息举报为空。 */
    private String targetId;
    /** 举报原因。 */
    private ReportReasonType reasonType;
    /** 补充说明。 */
    private String details;
    /** 当前处理状态。 */
    private ReportStatus status;
    /** 处理人员主键。 */
    private Long handlerId;
    /** 处理时间，UTC+3。 */
    private LocalDateTime handledAt;
    /** 提交时间，UTC+3。 */
    private LocalDateTime created;
    /** 客服内部备注。 */
    private String handleRemark;
    /** 更新时间，UTC+3。 */
    private LocalDateTime modified;
    /** 按提交顺序保存的附件对象键数组。 */
    private String attachments;
    /** 提交时生成的对象快照。 */
    private String contentSnapshot;
}
