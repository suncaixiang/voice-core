package com.voice.room.model.view;


/**
 * 黑名单成员及拉黑记录。
 *
 * @author scx
 */
public record RoomBlacklistView(
        /** 被拉黑用户号。 */
        String userId,
        /** 昵称。 */
        String nickname,
        /** 头像键。 */
        String avatarKey,
        /** 操作用户号。 */
        String operatorUserId,
        /** 拉黑时间。 */
        java.time.LocalDateTime created) {
}
