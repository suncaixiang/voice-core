package com.voice.user.model;

import com.voice.user.enums.RedDotType;
import lombok.Data;

/**
 * 一类红点的版本和未读数。
 *
 * @author scx
 */
@Data
public class RedDotSnapshot {
    /** 红点类型。 */
    private RedDotType type;
    /** 最新版本。 */
    private long latestVersion;
    /** 已读版本。 */
    private long readVersion;

    /**
     * 是否有未读。
     */
    public boolean hasRedDot() {
        return latestVersion > readVersion;
    }

    /**
     * 未读数量。latest 不小于 read。
     */
    public long unreadCount() {
        return Math.max(0L, latestVersion - readVersion);
    }

    /**
     * 组装快照。没有这一行时两个版本都是 0。
     */
    public static RedDotSnapshot of(RedDotType type, long latestVersion, long readVersion) {
        RedDotSnapshot snapshot = new RedDotSnapshot();
        snapshot.setType(type);
        snapshot.setLatestVersion(latestVersion);
        snapshot.setReadVersion(readVersion);
        return snapshot;
    }
}
