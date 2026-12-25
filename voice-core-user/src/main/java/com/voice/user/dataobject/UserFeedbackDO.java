package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.voice.common.bean.AbstractObject;
import java.time.LocalDateTime;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * 已提交的问题反馈，入库后运营可直接查看。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
@ToString(onlyExplicitlyIncluded = true)
@TableName("user_feedback")
public class UserFeedbackDO extends AbstractObject {
    /** 反馈记录编号。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 提交人 8 位用户号，未登录提交时为空。 */
    private String userId;
    /** 问题类型代码。 */
    private String issueType;
    /** 用户填写的问题描述。 */
    private String description;
    /** 选填的 WhatsApp 号码，按字符串保存。 */
    private String whatsapp;
    /** 提交时的 App 版本。 */
    private String appVersion;
    /** 提交时的客户端平台，IOS 或 ANDROID。 */
    private String platform;
    /** 提交时的手机机型。 */
    private String deviceModel;
    /** 提交时的操作系统版本。 */
    private String osVersion;
    /** 提交时的客户端语言标签。 */
    @TableField("client_language")
    private String language;
    /** 只保存按提交顺序排列的对象键 JSON 数组，文件元数据从资源表读取。 */
    @TableField("attachments")
    private String attachmentKeys;
    /** 提交时间，UTC+3。 */
    private LocalDateTime created;
    /** 更新时间，UTC+3。 */
    private LocalDateTime modified;
}
