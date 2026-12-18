package com.voice.room.model;

import lombok.Data;

/**
 * 后台房间分页。空条件表示不筛选。
 *
 * @author scx
 */
@Data
public class RoomAdminQuery {
    /** 房主 8 位用户号。空表示不限。 */
    private String ownerUserId;
    /** ACTIVE 或 DISSOLVED。空表示不限。 */
    private String status;
    /** 页码，从 1 开始。 */
    private Integer page;
    /** 每页条数。 */
    private Integer size;
}
