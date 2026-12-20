package com.voice.room.service.impl;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 签发和撤权共享的声网应用配置，不在日志中输出凭证。
 *
 * @author scx
 */
@Component
class RoomRtcConfig {
    /** 听众凭证有效秒数。 */
    @Value("${voice.agora.rtc.ttl-seconds:300}")
    int ttlSeconds = 300;

    /** 声网应用编号。 */
    @Value("${voice.agora.rtc.app-id:}")
    String appId;

    /** 声网签名证书。 */
    @Value("${voice.agora.rtc.app-certificate:}")
    String certificate;

    /** 频道管理客户编号。 */
    @Value("${voice.agora.rtc.customer-id:}")
    String customer;

    /** 频道管理密钥。 */
    @Value("${voice.agora.rtc.customer-secret:}")
    String secret;
}
