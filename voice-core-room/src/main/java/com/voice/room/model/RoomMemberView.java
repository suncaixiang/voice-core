package com.voice.room.model;

import com.voice.room.enums.RoomRole;

/**
 * 房间成员展示。昵称和头像在拼页时从账号表补。
 *
 * @author scx
 */
public record RoomMemberView(
        /** 8 位用户号。 */
        String userId,
        /** 昵称。未查到账号时为空。 */
        String nickname,
        /** 头像对象键。未查到或未公开时为空。 */
        String avatarKey,
        /** 房间身份。 */
        RoomRole roomRole,
        /** 是否仍在本房。管理员名单里离线也保留。 */
        boolean online,
        /** 进房时间，纪元毫秒。未进房的管理员为空。 */
        Long joinTime
) {
}
