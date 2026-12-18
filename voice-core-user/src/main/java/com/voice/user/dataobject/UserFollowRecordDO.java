package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 关注、取关流水，对应 voice.user_follow_record。
 *
 * @author scx
 */
@Data
@TableName("user_follow_record")
public class UserFollowRecordDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 关注人 8 位用户号。 */
    private String followerId;
    /** 被关注人 8 位用户号。 */
    private String followingId;
    /** 动作，见 {@link com.voice.user.enums.FollowRecordType}。 */
    private String recordType;
    /** 写入时间。 */
    private LocalDateTime created;
}
