package com.voice.config.enums;

/**
 * Banner 展示位置。一条记录只属于一个位置。
 *
 * @author scx
 */
public enum BannerPlacement {
    /** 首页。 */
    HOME,
    /** 发现页。 */
    DISCOVER,
    /** 所有房间共用的房间页。 */
    ROOM;

    /**
     * 按名称解析位置，不区分大小写。
     *
     * @param raw 位置
     * @return 位置
     */
    public static BannerPlacement parse(String raw) {
        return EnumCodes.parse(BannerPlacement.class, raw, "位置不正确");
    }
}
