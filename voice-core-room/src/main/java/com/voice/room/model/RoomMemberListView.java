package com.voice.room.model;

import java.util.List;

/**
 * Redis 名单快照。原子批次返回总数、版本和本批成员。
 *
 * @author scx
 */
public record RoomMemberListView(
        /** 名单总人数。在线名单是当前在房人数。 */
        long total,
        /** WebSocket 事件版本。 */
        long version,
        /** 仅成员或角色变动时推进的游标版本。 */
        long memberVersion,
        /** 本批成员。 */
        List<RoomMemberView> list
) {
    /**
     * 固化同一版本的名单快照，空页使用空列表。
     */
    @SuppressWarnings("PMD.UnusedAssignment")
    public RoomMemberListView {
        list = list == null ? List.of() : List.copyOf(list);
    }

    /**
     * 本批成员。返回副本。
     */
    @Override
    public List<RoomMemberView> list() {
        return List.copyOf(list);
    }
}
