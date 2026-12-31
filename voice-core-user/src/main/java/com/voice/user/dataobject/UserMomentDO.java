package com.voice.user.dataobject;

import lombok.EqualsAndHashCode;
import com.voice.common.bean.AbstractObject;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户动态，对应 voice.user_moment。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
@TableName("user_moment")
public class UserMomentDO extends AbstractObject {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 作者 8 位用户号。 */
    private String userId;
    /** 正文，屏蔽词替换后保存，可空。 */
    private String content;
    /** 图片张数，0 到 9。 */
    private Integer imageCount;
    /** 点赞数。 */
    private Integer likeCount;
    /** 未删除的一级评论及所有回复的总数。 */
    private Integer commentCount;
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
    /** 更新时间。 */
    private LocalDateTime modified;
}
