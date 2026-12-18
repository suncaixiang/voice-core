package com.voice.user.im.model;

/**
 * 聊天列表需要的公开资料。不含等级。
 *
 * @author scx
 */
public record ImProfileView(
        /** 8 位展示号。 */
        String userId,
        /** 声网 username。无本地行时仍按规则算出。 */
        String imUserId,
        /** 昵称。 */
        String nickname,
        /** 已公开头像对象键。 */
        String avatarKey
) {
}
