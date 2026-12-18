package com.voice.room.service.impl;

import java.util.List;

/**
 * 单间房的在线快照。用户号仅用于批量读取公开头像，不对客户端返回。
 *
 * @author scx
 */
record RoomOnlinePreview(
        /** 保留前导零的房间号。 */
        String roomNo,
        /** 已确认在房的总人数，在线房间列表额外排除待清理的过期心跳。 */
        long onlineCount,
        /** 按进房顺序选出的头像候选用户号。 */
        List<String> userIds
) {
    /** 空房使用不可变空列表。 */
    @SuppressWarnings("PMD.UnusedAssignment")
    RoomOnlinePreview {
        userIds = userIds == null ? List.of() : List.copyOf(userIds);
    }

    /** 不允许后续展示转换修改快照中的成员顺序。 */
    @Override
    public List<String> userIds() {
        return List.copyOf(userIds);
    }
}
