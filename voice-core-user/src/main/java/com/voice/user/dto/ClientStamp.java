package com.voice.user.dto;

/**
 * 登录时附带的客户端信息。只写进会话做辅助记录，不能单独当作登录凭证。
 *
 * @author scx
 */
public record ClientStamp(
        /** 设备号。 */
        String deviceId,
        /** 客户端版本。 */
        String appVersion,
        /** 平台，IOS 或 ANDROID。 */
        String platform,
        /** 语言。 */
        String language
) {
}
