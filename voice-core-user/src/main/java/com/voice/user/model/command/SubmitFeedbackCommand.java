package com.voice.user.model.command;

import com.voice.common.bean.AbstractObject;
import java.util.List;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * 提交问题反馈，登录与注册问题允许匿名提交。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
@ToString(onlyExplicitlyIncluded = true)
public class SubmitFeedbackCommand extends AbstractObject {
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
    /** 反馈附件对象键，按展示顺序排列。 */
    private List<String> objectKeys;
}
