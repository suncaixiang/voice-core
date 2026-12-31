package com.voice.user.model;

import java.time.LocalDateTime;

/**
 * 动态点赞名单中的用户资料和分页位置。
 *
 * @author scx
 */
public record MomentLikeView(
        /** 点赞记录主键，仅用于生成游标。 */
        long id,
        /** 点赞人 8 位用户号。 */
        String userId,
        /** 点赞人昵称。 */
        String nickname,
        /** 当前已公开的头像对象键。 */
        String avatarKey,
        /** 点赞时间，UTC+3。 */
        LocalDateTime likedAt) {
}
