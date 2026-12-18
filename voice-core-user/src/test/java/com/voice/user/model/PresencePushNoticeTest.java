package com.voice.user.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 推送载荷只拆第一段竖线，帧 JSON 里可以再有竖线。
 *
 * @author scx
 */
class PresencePushNoticeTest {
    @Test
    void roundTripKeepsFrameJson() {
        String frame = "{\"type\":\"red_dot_changed\",\"redDots\":[]}";
        PresencePushNotice notice = new PresencePushNotice("11", frame);
        PresencePushNotice parsed = PresencePushNotice.parse(notice.payload());
        assertEquals("11", parsed.userId());
        assertEquals(frame, parsed.frame());
    }

    @Test
    void blankOrBrokenPayloadIsIgnored() {
        assertNull(PresencePushNotice.parse(null));
        assertNull(PresencePushNotice.parse(" "));
        assertNull(PresencePushNotice.parse("no-pipe"));
        assertNull(PresencePushNotice.parse("|frame"));
        assertEquals("abc", PresencePushNotice.parse("abc|frame").userId());
    }
}
