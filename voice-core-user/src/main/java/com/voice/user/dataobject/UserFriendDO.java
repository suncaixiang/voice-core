package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 本人视角的有效互关好友，双方各有一条记录。
 *
 * @author scx
 */
@Data
@TableName("user_friend")
public class UserFriendDO {
    /** 存储主键，解除拉黑重建时可以变化。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 名单所属用户的 8 位用户号。 */
    private String userId;
    /** 好友的 8 位用户号。 */
    private String friendUserId;
    /** 双方关注时间的较晚值，恢复互关时保留。 */
    private LocalDateTime friendAt;
    /** 双方关注主键的较大值，兼容原好友游标。 */
    private Long sortFollowId;
    /** 本行创建时间，由数据库维护。 */
    private LocalDateTime created;
    /** 本行更新时间，由数据库维护。 */
    private LocalDateTime modified;
}
