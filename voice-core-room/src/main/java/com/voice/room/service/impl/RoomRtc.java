package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.agora.token.ChatTokenPacker;
import com.voice.room.model.RoomSessionView;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;

/**
 * 校验声网配置，为本次房间会话分配 UID 并签发听众凭证。
 *
 * @author scx
 */
@Component
class RoomRtc {
    /** 签发配置和进房前的配置完整性检查。 */
    @Resource
    private RoomRtcConfig config;

    /** 分配临时声网编号。 */
    private final SecureRandom random = new SecureRandom();

    /** 缺少配置时在切房之前失败。 */
    void requireConfigured() {
        if (!config.appId.matches("[a-fA-F0-9]{32}") || !config.certificate.matches("[a-fA-F0-9]{32}")
                || config.customer.isBlank() || config.secret.isBlank()) {
            throw new BizException(ErrorCode.BUSY, "声网 RTC 未配置");
        }
    }

    /** 每个新会话使用独立的非零声网编号。 */
    String uid() {
        // 每次新进房单独分配声网编号，降低旧撤权任务影响新连接的风险。
        return Integer.toString(random.nextInt(1, Integer.MAX_VALUE));
    }

    /** 只有进房和续签响应携带声网凭证。 */
    RoomSessionView issue(RoomSessionView session) {
        // 频道名保留房间号前导零，撤权时必须使用相同的命名规则。
        String channel = "r" + session.roomNo();
        String token = ChatTokenPacker.audience(config.appId, config.certificate, channel, Integer.toString(session.rtcUid()), config.ttlSeconds);
        return new RoomSessionView(session.roomNo(), session.sessionId(), session.roomRole(), session.confirmed(),
                session.onlineCount(), session.version(), session.rtcUid(), config.appId, channel, token, config.ttlSeconds);
    }
}
