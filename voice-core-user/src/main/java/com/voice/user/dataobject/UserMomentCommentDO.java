package com.voice.user.dataobject;

import lombok.EqualsAndHashCode;
import com.voice.common.bean.AbstractObject;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 动态评论，对应 voice.user_moment_comment。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
@TableName("user_moment_comment")
public class UserMomentCommentDO extends AbstractObject {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 动态主键。 */
    private Long momentId;
    /** 评论人 8 位用户号。 */
    private String userId;
    /** 正文，屏蔽词替换后保存。 */
    private String content;
    /** 所属一级评论主键。一级评论为空。回复一律挂在一级评论上。 */
    private Long parentId;
    /** 被回复用户 8 位号。一级评论为空。回复某条回复时仍是那条回复的作者。 */
    private String replyToUserId;
    /** 评论状态。 */
    private String status;
    /** 删除时间。未删为空。 */
    private LocalDateTime deletedAt;
    /** 删评角色。未删为空。 */
    private String deleteRole;
    /** 删除人。SELF、MOMENT_OWNER 为 8 位用户号，ADMIN 为后台账号主键。未删为空。 */
    private String deletedById;
    /** 评论时间。 */
    private LocalDateTime created;
    /** 更新时间。 */
    private LocalDateTime modified;
}
