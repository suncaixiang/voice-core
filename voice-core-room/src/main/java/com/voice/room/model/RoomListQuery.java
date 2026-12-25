package com.voice.room.model;

import lombok.Data;

/**
 * 房间列表游标分页。
 *
 * @author scx
 */
@Data
public class RoomListQuery {
    /** 由登录上下文绑定，供封面与成员头像选择本人视图。 */
    private String viewerUserId;
    /** 首页和发现页可按房间所属国家筛选。空表示全部国家。 */
    private String countryCode;
    /** 上一页游标。首页为空。 */
    private String cursor;
    /** 每页条数。缺省 20，最大 50。 */
    private Integer size;
}
