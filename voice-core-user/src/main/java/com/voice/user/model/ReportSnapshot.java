package com.voice.user.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.voice.user.enums.ReportMessageType;
import java.util.List;
import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * 按对象选取的公开内容，拒绝将账号和房间的内部属性写入快照。
 *
 * @author scx
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Data
@EqualsAndHashCode(callSuper = false)
@ToString(onlyExplicitlyIncluded = true)
public class ReportSnapshot extends AbstractObject {
    /**
     * 取证来源，客户端提供的原文需要由客服核实。
     *
     * @author scx
     */
    public enum Origin {
        /** 业务库公开数据。 */
        SERVER,
        /** 客户端选中的单条消息。 */
        CLIENT
    }

    /** 内容来源。 */
    private Origin origin;
    /** 用户或内容发布者。 */
    private String userId;
    /** 昵称。 */
    private String nickname;
    /** 头像对象键。 */
    private String avatarKey;
    /** 背景图对象键。 */
    private String backgroundKey;
    /** 性别。 */
    private String gender;
    /** 用户或房间简介。 */
    private String introduction;
    /** 动态编号。 */
    private String momentId;
    /** 提交时展示的动态图片。 */
    private List<String> imageKeys;
    /** 评论编号。 */
    private String commentId;
    /** 上级评论编号。 */
    private String parentId;
    /** 被回复用户号。 */
    private String replyToUserId;
    /** 关联的七位房间号。 */
    private String roomNo;
    /** 房主用户号。 */
    private String ownerUserId;
    /** 房间名称。 */
    private String name;
    /** 公开房间封面对象键。 */
    private String coverKey;
    /** 房间公告。 */
    private String announcement;
    /** 被举报的消息类型。 */
    private ReportMessageType messageType;
    /** 正文、评论原文、消息原文或消息原图对象键。 */
    private String content;
}
