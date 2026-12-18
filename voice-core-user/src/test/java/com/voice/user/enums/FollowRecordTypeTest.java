package com.voice.user.enums;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 流水 record_type 是关注或取关。
 *
 * @author scx
 */
class FollowRecordTypeTest {
    @Test
    void namesMatchWire() {
        assertEquals("FOLLOW", FollowRecordType.FOLLOW.name());
        assertEquals("UNFOLLOW", FollowRecordType.UNFOLLOW.name());
        assertEquals(1, FollowRecordType.FOLLOW.delta());
        assertEquals(-1, FollowRecordType.UNFOLLOW.delta());
        assertTrue(FollowRecordType.FOLLOW.matches("FOLLOW"));
        assertTrue(FollowRecordType.UNFOLLOW.matches("UNFOLLOW"));
    }
}
