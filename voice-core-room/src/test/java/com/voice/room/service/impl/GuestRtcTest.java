package com.voice.room.service.impl;

import com.voice.infrastructure.agora.token.ChatTokenPacker;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomSessionView;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mockStatic;

/**
 * 验证游客进房和续签只申请当前频道的听众凭证。
 *
 * @author scx
 */
class GuestRtcTest {
    /** 进房未确认与在房续签使用相同的听众授权。 */
    @Test
    void guestAlwaysReceivesAudienceToken() {
        var config = new RoomRtcConfig();
        var rtc = new RoomRtc();
        ReflectionTestUtils.setField(rtc, "config", config);
        try (var tokens = mockStatic(ChatTokenPacker.class)) {
            tokens.when(() -> ChatTokenPacker.audience(config.appId, config.certificate, "r0123456", "123", config.ttlSeconds))
                    .thenReturn("audience");
            for (boolean confirmed : new boolean[]{false, true}) {
                var session = new RoomSessionView("0123456", "sid", RoomRole.GUEST, confirmed, 1, 1, 123, null, null, null, 0);
                var signed = rtc.issue(session);
                assertEquals("audience", signed.rtcToken());
                assertEquals(RoomRole.GUEST, signed.roomRole());
                assertEquals(confirmed, signed.confirmed());
            }
        }
    }
}
