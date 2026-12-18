package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 动态点赞，对应 voice.user_moment_like。
 *
 * @author scx
 */
@Data
@TableName("user_moment_like")
public class UserMomentLikeDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 动态主键。 */
    private Long momentId;
    /** 点赞人 8 位用户号。 */
    private String userId;
    /** 点赞时间。 */
    private LocalDateTime created;
}
