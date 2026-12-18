package com.voice.room.model;

import lombok.Data;

/**
 * 房间背景图库分页。空条件表示不筛选。
 *
 * @author scx
 */
@Data
public class RoomBackgroundQuery {
    /** 1 启用，0 停用。空表示不限。 */
    private Integer enabled;
    /** 页码，从 1 开始。 */
    private Integer page;
    /** 每页条数。 */
    private Integer size;
}
