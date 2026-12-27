package com.voice.user.dto;

/**
 * 登录、转正时的客户端信息，供会话和三方登录记录使用。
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
        String language,
        /** 手机机型，可选。 */
        String deviceModel,
        /** 操作系统版本，可选。 */
        String osVersion
) {
    /** 仅提供基础设备信息时，保留机型和系统版本未上报的语义。 */
    public ClientStamp(String deviceId, String appVersion, String platform, String language) {
        this(deviceId, appVersion, platform, language, null, null);
    }
}
