package com.voice.user.model;

import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 客户端看到的一条动态。含关注、点赞和头像。运营后台不用这个类型。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class MomentView extends AbstractObject {
    /** 动态主键。 */
    private Long id;
    /** 作者 8 位用户号。 */
    private String userId;
    /** 作者昵称。 */
    private String nickname;
    /** 作者已公开头像对象键。 */
    private String avatarKey;
    /** 正文。 */
    private String content;
    /** 图片。 */
    private List<MomentImageView> images;
    /** 点赞数。 */
    private Integer likeCount;
    /** 未删除的一级评论及所有回复的总数。 */
    private Integer commentCount;
    /** 当前用户是否已赞。匿名为 false。 */
    private Boolean liked;
    /** 当前登录人能否关注作者。未登录且作者正常时为 true。自己、已关注、好友、任一方不是正常账号为 false。 */
    private Boolean followable;
    /** 帖级状态。 */
    private String status;
    /** 删除时间。未删为空。 */
    private LocalDateTime deletedAt;
    /** 删除人类型。未删为空。 */
    private String deletedByType;
    /** 删除人。作者自删为 8 位用户号，运营为后台账号主键。未删为空。 */
    private String deletedById;
    /** 发布时间。 */
    private LocalDateTime created;
}
