package com.voice.room.model;

import java.util.List;

/**
 * 房主名下的建房记录和当前仍有效的房间。
 *
 * @author scx
 */
public record RoomOwnership(
        /** 曾经建过房间，含运营代建和已经解散的房间。 */
        boolean hasCreated,
        /** 房主可见的有效房间详情，没有有效房间时为空。 */
        RoomView room
) {
    /** 固化查询时的房间资料，避免后续展示转换改变查询结果。 */
    public RoomOwnership(boolean hasCreated, RoomView room) {
        this.hasCreated = hasCreated;
        this.room = room == null ? null : room.clone(RoomView.class);
        if (this.room != null) {
            // 属性复制保留集合引用，需要单独固定头像列表。
            this.room.setOnlineAvatarKeys(List.copyOf(room.getOnlineAvatarKeys()));
        }
    }

    /** 调用方只能修改自己的房间资料副本。 */
    @Override
    public RoomView room() {
        return room == null ? null : room.clone(RoomView.class);
    }
}
