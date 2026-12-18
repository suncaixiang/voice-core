package com.voice.user.model;

import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 运营后台看到的一条评论。不含头像。可含已删除及删除人。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class AdminMomentCommentView extends AbstractObject {
    /** 评论主键。 */
    private Long id;
    /** 动态主键。 */
    private Long momentId;
    /** 评论人 8 位用户号。 */
    private String userId;
    /** 评论人昵称。 */
    private String nickname;
    /** 正文。 */
    private String content;
    /** 所属一级评论主键。一级评论为空。回复一律挂在一级评论上。 */
    private Long parentId;
    /** 被回复者 8 位用户号。一级评论为空。 */
    private String replyToUserId;
    /** 评论状态。 */
    private String status;
    /** 删除时间。未删为空。 */
    private LocalDateTime deletedAt;
    /** 删评角色。未删为空。 */
    private String deleteRole;
    /** 删除人。未删为空。SELF、MOMENT_OWNER 为 8 位用户号，ADMIN 为后台账号主键。 */
    private String deletedById;
    /** 评论时间。 */
    private LocalDateTime created;
}
