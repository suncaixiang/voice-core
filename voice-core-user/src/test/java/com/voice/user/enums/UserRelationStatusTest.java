package com.voice.user.enums;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 登录者视角的关系码。
 *
 * @author scx
 */
class UserRelationStatusTest {
    @Test
    void ofUsesBothDirections() {
        assertEquals(UserRelationStatus.NONE, UserRelationStatus.of(false, false));
        assertEquals(UserRelationStatus.FOLLOWING, UserRelationStatus.of(true, false));
        assertEquals(UserRelationStatus.FOLLOWED, UserRelationStatus.of(false, true));
        assertEquals(UserRelationStatus.FRIEND, UserRelationStatus.of(true, true));
        assertEquals(0, UserRelationStatus.NONE.code());
        assertEquals(3, UserRelationStatus.FRIEND.code());
    }
}
