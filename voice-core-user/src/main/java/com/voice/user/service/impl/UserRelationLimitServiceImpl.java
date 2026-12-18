package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.config.dataobject.UserSettingDO;
import com.voice.config.service.UserSettingService;
import com.voice.user.service.UserRelationLimitService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

/**
 * 从用户设置缓存读上限。不在事务里打外部 HTTP。
 *
 * @author scx
 */
@Service
public class UserRelationLimitServiceImpl implements UserRelationLimitService {
    /** 没有配置时的关注上限。 */
    static final int DEFAULT_FOLLOWING = 1000;
    /** 没有配置时的好友上限。 */
    static final int DEFAULT_FRIEND = 500;

    /** 用户设置。 */
    @Resource
    private UserSettingService settings;

    /**
     * 普通账号关注上限。没有配置或小于 1 时按 1000。
     *
     * @return 上限
     */
    @Override
    public int followingLimit() {
        return positive(cached().getFollowingLimit(), DEFAULT_FOLLOWING);
    }

    /**
     * 普通账号好友上限。没有配置或小于 1 时按 500。
     *
     * @return 上限
     */
    @Override
    public int friendLimit() {
        return positive(cached().getFriendLimit(), DEFAULT_FRIEND);
    }

    /**
     * 当前关注数已经达到上限时拒绝新关注。
     *
     * @param followingCount 当前关注数，没有统计行时为 0
     */
    @Override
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
    @Override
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
    @Override
    public void assertTargetFriend(int friendCount) {
        // 对方好友已满时拒绝，避免单边关注过去却成不了好友。
        if (friendCount >= friendLimit()) {
            throw new BizException(ErrorCode.TARGET_FRIEND_LIMIT_REACHED);
        }
    }

    /**
     * 读缓存里的整份设置。没有这一行时按缺省上限。
     */
    private UserSettingDO cached() {
        UserSettingDO row = settings.cached();
        return row == null ? new UserSettingDO() : row;
    }

    /**
     * 配置为空或小于 1 时用缺省上限。
     *
     * @param value    用户设置里的上限
     * @param fallback 缺省
     * @return 至少为 1
     */
    private static int positive(Integer value, int fallback) {
        // 配置为空或小于 1 时用缺省上限，避免 0 把所有关注都拒绝。
        if (value == null || value < 1) {
            return fallback;
        }
        return value;
    }
}
