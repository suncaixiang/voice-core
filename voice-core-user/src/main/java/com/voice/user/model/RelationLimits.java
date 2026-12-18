package com.voice.user.model;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

/**
 * 同一次关注操作使用的关系上限和双方校验规则。
 *
 * @param followingLimit 关注上限
 * @param friendLimit 好友上限
 * @author scx
 */
public record RelationLimits(int followingLimit, int friendLimit) {
    /**
     * 当前关注数已经达到上限时拒绝新关注。
     *
     * @param followingCount 当前关注数，没有统计行时为 0
     */
    public void assertFollowing(int followingCount) {
        // 已经达到上限就不能再关注。没有统计行时 followingCount 为 0。
        if (followingCount >= followingLimit()) {
            throw new BizException(ErrorCode.FOLLOWING_LIMIT_REACHED);
        }
    }

    /**
     * 这次关注会变成好友，且自己好友数已满时拒绝。
     *
     * @param friendCount 自己当前好友数
     */
    public void assertFriend(int friendCount) {
        // 对方已经关注我时才会走到这里。自己好友满了，这次关注不能变成好友。
        if (friendCount >= friendLimit()) {
            throw new BizException(ErrorCode.FRIEND_LIMIT_REACHED);
        }
    }

    /**
     * 这次关注会变成好友，且对方好友数已满时拒绝。
     *
     * @param friendCount 对方当前好友数
     */
    public void assertTargetFriend(int friendCount) {
        // 对方好友已满时拒绝，避免单边关注过去却成不了好友。
        if (friendCount >= friendLimit()) {
            throw new BizException(ErrorCode.TARGET_FRIEND_LIMIT_REACHED);
        }
    }
}
