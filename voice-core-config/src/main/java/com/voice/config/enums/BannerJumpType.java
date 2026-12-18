package com.voice.config.enums;

/**
 * Banner 点击后的打开方式。去哪个内部页面由页面编码决定。
 *
 * @author scx
 */
public enum BannerJumpType {
    /** 内部页面。 */
    INTERNAL,
    /** App 内嵌 H5。 */
    EMBEDDED_H5,
    /** 系统浏览器打开的外链。 */
    EXTERNAL;

    /**
     * 按名称解析打开方式，不区分大小写。
     *
     * @param raw 打开方式
     * @return 打开方式
     */
    public static BannerJumpType parse(String raw) {
        return EnumCodes.parse(BannerJumpType.class, raw, "跳转类型不正确");
    }
}
