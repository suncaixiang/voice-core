package com.voice.user.im;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 声网 username 用内部主键，不用 8 位展示号。
 *
 * @author scx
 */
class ImUserIdsTest {
    @Test
    void usesPublicUserId() {
        assertEquals("u100001", ImUserIds.of("100001"));
        assertEquals("u1", ImUserIds.of("1"));
    }
}
