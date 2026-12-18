package com.voice.user.enums;

/**
 * 登录者视角的两人关系。
 *
 * @author scx
 */
public enum UserRelationStatus {
    /** 互不关注。 */
    NONE(0),
    /** 我关注了对方，对方没有关注我。 */
    FOLLOWING(1),
    /** 对方关注了我，我没有关注对方。 */
    FOLLOWED(2),
    /** 互相关注，即好友。 */
    FRIEND(3);

    /** 接口里的数字。 */
    private final int numericCode;

    UserRelationStatus(int numericCode) {
        this.numericCode = numericCode;
    }

    /**
     * 接口使用的数字码。
     */
    public int code() {
        return numericCode;
    }

    /**
     * 按是否关注、是否被关注算出关系。
     *
     * @param following 我是否关注对方
     * @param followed  对方是否关注我
     * @return 关系
     */
    public static UserRelationStatus of(boolean following, boolean followed) {
        // 互关才是好友，单方面关注不能进这一档。
        if (following && followed) {
            return FRIEND;
        }
        // 互关已经返回，这里只剩我关注了对方。
        if (following) {
            return FOLLOWING;
        }
        // 我没关注对方时，只可能是被关注或无关系。
        if (followed) {
            return FOLLOWED;
        }
        return NONE;
    }
}
