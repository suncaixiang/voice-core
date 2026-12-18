package com.voice.user.model;

import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 运营后台看到的一条动态。不含关注、点赞、评论数和头像。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class AdminMomentView extends AbstractObject {
    /** 动态主键。 */
    private Long id;
    /** 作者 8 位用户号。 */
    private String userId;
    /** 作者昵称。 */
    private String nickname;
    /** 正文。 */
    private String content;
    /** 图片。待审和拒绝位已经换成默认动态图对象键。 */
    private List<MomentImageView> images;
    /** 帖级状态。 */
    private String status;
    /** 删除时间。未删为空。 */
    private LocalDateTime deletedAt;
    /** 删除人类型。未删为空。 */
    private String deletedByType;
    /** 删除人主键。未删为空。 */
    private String deletedById;
    /** 发布时间。 */
    private LocalDateTime created;
}
