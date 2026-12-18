package com.voice.user;

import com.voice.user.dto.PlatformIdentityDTO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 平台邮箱空白当成没有，不把空串入库。
 *
 * @author scx
 */
class PlatformIdentityDTOTest {
    @Test
    void blankEmailBecomesNull() {
        assertNull(new PlatformIdentityDTO("sub", "n", "u", "  ").email());
        assertNull(new PlatformIdentityDTO("sub", "n", "u", null).email());
        assertEquals("a@b.com", new PlatformIdentityDTO("sub", "n", "u", " a@b.com ").email());
    }
}
