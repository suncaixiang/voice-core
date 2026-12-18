package com.voice.user.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 资料图片键的保留和清除。
 *
 * @author scx
 */
class ProfileImagesTest {
    @Test
    void omittedKeyKeepsTheCurrentOne() {
        assertEquals("avatar/20261207/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.jpg",
                ProfileImages.resolve("avatar/20261207/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.jpg", null));
        assertFalse(ProfileImages.changed("avatar/20261207/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.jpg",
                "avatar/20261207/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.jpg"));
    }

    @Test
    void blankKeyClearsTheImage() {
        assertNull(ProfileImages.resolve("avatar/20261207/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.jpg", " "));
        assertTrue(ProfileImages.changed("avatar/20261207/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.jpg", null));
    }
}
