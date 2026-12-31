package com.voice.user.model;

import com.voice.user.enums.UserRelationStatus;

import java.time.LocalDateTime;

/**
 * 好友名单的查询结果，包含对方公开资料和原互关游标。
 *
 * @author scx
 */
public record FriendListRow(
        /** 同秒互关的排序编号。 */
        long sortFollowId,
        /** 对方的 8 位用户号。 */
        String userId,
        /** 当前昵称。 */
        String nickname,
        /** 当前公开的头像对象键。 */
        String avatarKey,
        /** 成为好友的时间，UTC+3。 */
        LocalDateTime friendAt) {

    /** 名单查询已经确认互关，避免组装时再次查询关系产生不同快照。 */
    public RelationMember member() {
        RelationMember member = new RelationMember();
        member.setUserId(userId);
        member.setNickname(nickname);
        member.setAvatarKey(avatarKey);
        member.setRelationCreatedAt(friendAt);
        member.setRelationStatus(UserRelationStatus.FRIEND);
        return member;
    }
}
