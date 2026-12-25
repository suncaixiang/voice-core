package com.voice.room.model;

import com.voice.room.enums.RoomDissolveReviewStatus;
import lombok.Data;

/**
 * 运营分页查询解散申请的条件。
 *
 * @author scx
 */
@Data
public class RoomDissolveQuery {
    /** 七位房间号，空时不限。 */
    private String roomNo;
    /** 审核状态，空时不限。 */
    private RoomDissolveReviewStatus reviewStatus;
    /** 页码。 */
    private Integer page;
    /** 每页条数。 */
    private Integer size;
}
