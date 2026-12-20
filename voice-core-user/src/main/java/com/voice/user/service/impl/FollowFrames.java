package com.voice.user.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.OutboxFrameType;
import com.voice.user.enums.RedDotType;
import com.voice.user.enums.UserRelationStatus;
import com.voice.user.manager.PushFrames;
import com.voice.user.model.RedDotSnapshot;
import com.voice.user.model.OutboxFrame;
import com.voice.user.service.BizOutboxPublisher;
import com.voice.user.service.RedDotService;

import java.util.ArrayList;
import java.util.List;

/**
 * 新关注的红点和关系出站帧。取关不走这里。
 *
 * @author scx
 */
final class FollowFrames {
    private FollowFrames() {
    }

    /**
     * 写双方红点和关系出站帧。成好友时双方再加好友红点。
     *
     * @param redDots       红点
     * @param outbox        出站帧
     * @param json          帧 JSON
     * @param from          关注人
     * @param target        被关注人
     * @param becameFriends 写数量时对方是否已关注自己
     */
    static void notifyFollow(RedDotService redDots, BizOutboxPublisher outbox, ObjectMapper json,
                             UserAccountDO from, UserAccountDO target, boolean becameFriends) {
        String followerId = from.getUserId();
        String followingId = target.getUserId();
        List<RedDotSnapshot> fromDots = unreadDots(redDots, followerId, RedDotType.FOLLOWING, becameFriends);
        List<RedDotSnapshot> toDots = unreadDots(redDots, followingId, RedDotType.FOLLOWER, becameFriends);
        UserRelationStatus fromStatus = becameFriends ? UserRelationStatus.FRIEND : UserRelationStatus.FOLLOWING;
        UserRelationStatus toStatus = becameFriends ? UserRelationStatus.FRIEND : UserRelationStatus.FOLLOWED;
        // 关系写入前已锁定双方账号。每个收件人只入队一次，保留各自的帧顺序。
        outbox.enqueueBatch(followerId, List.of(
                new OutboxFrame(OutboxFrameType.RED_DOT_CHANGED, PushFrames.redDotChanged(json, fromDots)),
                new OutboxFrame(OutboxFrameType.USER_RELATION_CHANGED,
                        PushFrames.userRelationChanged(json, followingId, fromStatus))));
        outbox.enqueueBatch(followingId, List.of(
                new OutboxFrame(OutboxFrameType.RED_DOT_CHANGED, PushFrames.redDotChanged(json, toDots)),
                new OutboxFrame(OutboxFrameType.USER_RELATION_CHANGED,
                        PushFrames.userRelationChanged(json, followerId, toStatus)),
                new OutboxFrame(OutboxFrameType.USER_FOLLOWED, PushFrames.userFollowed(json, followerId, toStatus))));
    }

    /**
     * 关注红点。成好友时再加一类好友红点。
     *
     * @param redDots       红点
     * @param userId     8 位用户号
     * @param type          关注或粉丝
     * @param becameFriends 是否互相关注
     * @return 这次写下的红点快照
     */
    private static List<RedDotSnapshot> unreadDots(RedDotService redDots, String userId, RedDotType type,
                                                   boolean becameFriends) {
        List<RedDotSnapshot> dots = new ArrayList<>();
        dots.add(redDots.markUnread(userId, type));
        // 互相关注时双方的好友红点也加一。
        if (becameFriends) {
            dots.add(redDots.markUnread(userId, RedDotType.FRIEND));
        }
        return dots;
    }
}
