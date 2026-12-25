package com.voice.user.model;

import com.voice.common.bean.AbstractObject;
import java.time.LocalDateTime;
import java.util.List;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * 后台查看的问题反馈，包含按提交顺序排列的附件。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
@ToString(onlyExplicitlyIncluded = true)
public class AdminFeedbackView extends AbstractObject {
    /** 反馈记录编号。 */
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
    private String language;
    /** 提交时间，UTC+3。 */
    private LocalDateTime created;
    /** 反馈中的图片和视频对象键，按提交顺序排列。 */
    private List<String> objectKeys = List.of();
}
