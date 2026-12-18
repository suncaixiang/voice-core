package com.voice.room.model;

import java.util.List;

/**
 * 房间成员或管理员一页。在线名单带游标，管理员名单一次返回。
 *
 * @author scx
 */
public record RoomMemberPageView(
        /** 成员状态版本。客户端按版本去重推送。 */
        long version,
        /** 本页成员。 */
        List<RoomMemberView> items,
        /** 下一页游标。没有下一页时为空。 */
        String nextCursor
) {
    /**
     * 名单拷成不可变副本。
     */
    @SuppressWarnings("PMD.UnusedAssignment")
    public RoomMemberPageView {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /**
     * 本页成员。返回副本。
     */
    @Override
    public List<RoomMemberView> items() {
        return List.copyOf(items);
    }
}
