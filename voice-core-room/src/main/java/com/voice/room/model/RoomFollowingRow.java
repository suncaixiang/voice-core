package com.voice.room.model;

import com.voice.room.dataobject.RoomInfoDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 我关注的房间查询行。房间字段来自未解散的 room_info，游标用关注边。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class RoomFollowingRow extends RoomInfoDO {
    /** 关注边主键。拼下一页游标用。 */
    private Long followId;
    /** 关注时间。 */
    private LocalDateTime followedAt;
}
