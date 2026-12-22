package com.voice.user.model.command;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import com.voice.common.bean.AbstractObject;
import java.util.List;
import com.voice.user.enums.ReportSource;
import com.voice.user.enums.ReportMessageType;
import com.voice.user.enums.ReportReasonType;

/**
 * 已绑定当前登录账号的举报内容。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
@ToString(onlyExplicitlyIncluded = true)
public class SubmitReportCommand extends AbstractObject {
    /** 举报入口。 */
    private ReportSource source;
    /** 被举报的用户号、房间号或内容编号。 */
    private String targetId;
    /** 消息发送人用户号。 */
    private String targetUserId;
    /** 公屏或房间资料卡对应的房间号。 */
    private String roomNo;
    /** 消息类型。 */
    private ReportMessageType messageType;
    /** 消息原文或原图对象键。 */
    private String messageContent;
    /** 举报原因。 */
    private ReportReasonType reasonType;
    /** 举报人补充说明。 */
    private String details;
    /** 有序的截图与录屏对象键。 */
    private List<String> objectKeys;
    /** 登录上下文中的举报人。 */
    private String reporterUserId;
    /** 受理回执语言。 */
    private String language;
}
