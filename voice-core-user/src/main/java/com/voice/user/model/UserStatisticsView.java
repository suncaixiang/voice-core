package com.voice.user.model;

import lombok.Data;

/**
 * 关注、粉丝和好友数量。上限只在自己的个人中心带上。
 *
 * @author scx
 */
@Data
public class UserStatisticsView {
    /** 关注数。 */
    private int followingCount;
    /** 粉丝数。 */
    private long followerCount;
    /** 好友数。 */
    private int friendCount;
    /** 关注上限。别人主页不填。 */
    private Integer followingLimit;
    /** 好友上限。别人主页不填。 */
    private Integer friendLimit;

    /**
     * 只有三个数量，没有上限。
     */
    public static UserStatisticsView counts(int followingCount, long followerCount, int friendCount) {
        UserStatisticsView view = new UserStatisticsView();
        view.setFollowingCount(followingCount);
        view.setFollowerCount(followerCount);
        view.setFriendCount(friendCount);
        return view;
    }
}
