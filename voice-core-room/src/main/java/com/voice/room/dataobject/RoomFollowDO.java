package com.voice.room.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 房间关注边，对应 voice.room_follow。取消关注物理删除。
 *
 * @author scx
 */
@Data
@TableName("room_follow")
public class RoomFollowDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 关注人 8 位用户号。 */
    private String userId;
    /** 7 位房间号。 */
    private String roomNo;
    /** 关注时间。 */
    private LocalDateTime created;
}
