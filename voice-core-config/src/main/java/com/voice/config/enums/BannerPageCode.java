package com.voice.config.enums;

/**
 * 内部页面编码。只有内部跳转才填写。
 *
 * @author scx
 */
public enum BannerPageCode {
    /** 房间。跳转目标是房间号。 */
    ROOM,
    /** 个人主页。跳转目标是 8 位用户号。 */
    PROFILE;

    /**
     * 按名称解析页面编码，不区分大小写。
     *
     * @param raw 页面编码
     * @return 页面编码
     */
    public static BannerPageCode parse(String raw) {
        return EnumCodes.parse(BannerPageCode.class, raw, "页面编码不正确");
    }
}
