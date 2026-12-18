package com.voice.user.service;

/**
 * 关注和好友上限。本期只读 user_setting 的普通账号上限。
 *
 * @author scx
 */
public interface UserRelationLimitService {
    /**
     * 普通账号关注上限。没有配置时按 1000。
     *
     * @return 上限，至少为 1
     */
    int followingLimit();

    /**
     * 普通账号好友上限。没有配置时按 500。
     *
     * @return 上限，至少为 1
     */
    int friendLimit();

    /**
     * 关注数已满时拒绝。
     *
     * @param followingCount 当前关注数
     */
    void assertFollowing(int followingCount);

    /**
     * 自己将成好友且已满时拒绝。
     *
     * @param friendCount 当前好友数
     */
    void assertFriend(int friendCount);

    /**
     * 对方将成好友且已满时拒绝。
     *
     * @param friendCount 对方当前好友数
     */
    void assertTargetFriend(int friendCount);
}
