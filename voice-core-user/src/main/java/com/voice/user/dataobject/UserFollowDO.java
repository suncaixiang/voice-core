package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户关注，对应 voice.user_follow。取消关注物理删除。
 *
 * @author scx
 */
@Data
@TableName("user_follow")
public class UserFollowDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 关注人 8 位用户号。 */
    private String followerId;
    /** 被关注人 8 位用户号。 */
    private String followingId;
    /** 关注时间。 */
    private LocalDateTime created;
}
