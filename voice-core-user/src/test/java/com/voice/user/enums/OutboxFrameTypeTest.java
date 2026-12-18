package com.voice.user.enums;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 出站 type 与协议小写字符串一致。
 *
 * @author scx
 */
class OutboxFrameTypeTest {
    @Test
    void wireIsLowerSnake() {
        assertEquals("red_dot_changed", OutboxFrameType.RED_DOT_CHANGED.wire());
        assertEquals("user_relation_changed", OutboxFrameType.USER_RELATION_CHANGED.wire());
        assertEquals("user_followed", OutboxFrameType.USER_FOLLOWED.wire());
    }
}
