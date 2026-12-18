package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户关注统计，对应 voice.user_statistics。
 *
 * @author scx
 */
@Data
@TableName("user_statistics")
public class UserStatisticsDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 8 位用户号。 */
    private String userId;
    /** 关注数。 */
    private Integer followingCount;
    /** 粉丝数。 */
    private Long followerCount;
    /** 好友数。 */
    private Integer friendCount;
    /** 统计更新时间。 */
    private LocalDateTime modified;
}
