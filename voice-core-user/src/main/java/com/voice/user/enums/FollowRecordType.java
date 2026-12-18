package com.voice.user.enums;

/**
 * 关注流水的动作。库里的 record_type。
 *
 * @author scx
 */
public enum FollowRecordType {
    /** 关注。关注数、粉丝数加一。 */
    FOLLOW(1),
    /** 取关。关注数、粉丝数减一。 */
    UNFOLLOW(-1);

    /** 写入统计时的增量。关注为正，取关为负。 */
    private final int countDelta;

    FollowRecordType(int countDelta) {
        this.countDelta = countDelta;
    }

    /**
     * 写入统计时的增量。关注为 1，取关为 -1。
     */
    public int delta() {
        return countDelta;
    }

    /**
     * 是否等于库里的 record_type。
     */
    public boolean matches(String value) {
        return name().equals(value);
    }
}
