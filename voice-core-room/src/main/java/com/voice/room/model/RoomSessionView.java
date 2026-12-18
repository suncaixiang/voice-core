package com.voice.room.model;

import com.voice.room.enums.RoomRole;

/**
 * 房间会话及听众凭证。凭证只在申请进房时签发。
 *
 * @author scx
 */
public record RoomSessionView(
        /** 7 位房间号。 */
        String roomNo,
        /** 房间会话编号。 */
        String sessionId,
        /** 房间身份。 */
        RoomRole roomRole,
        /** 是否已确认进房。 */
        boolean confirmed,
        /** 当前在线人数。 */
        long onlineCount,
        /** 成员状态版本。 */
        long version,
        /** 当前会话的声网用户编号。 */
        int rtcUid,
        /** 声网应用编号。 */
        String rtcAppId,
        /** 听众频道。 */
        String rtcChannel,
        /** 仅申请进房时返回的听众凭证。 */
        String rtcToken,
        /** 凭证有效秒数。 */
        Integer rtcTtl
) {
    /**
     * 避免日志记下会话编号和声网凭证。
     */
    @Override
    public String toString() {
        return "RoomSessionView[roomNo=" + roomNo + "]";
    }
}
