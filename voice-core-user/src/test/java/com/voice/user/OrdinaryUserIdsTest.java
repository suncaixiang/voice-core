package com.voice.user;

import com.voice.user.util.OrdinaryUserIds;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author scx
 */
class OrdinaryUserIdsTest {
    @Test
    void skipsFancyAndReservedNumbers() {
        assertFalse(OrdinaryUserIds.ordinary("11111111"));
        assertFalse(OrdinaryUserIds.ordinary("12345678"));
        assertFalse(OrdinaryUserIds.ordinary("87654321"));
        assertFalse(OrdinaryUserIds.ordinary("12121212"));
        assertFalse(OrdinaryUserIds.ordinary("11223344"));
        assertFalse(OrdinaryUserIds.ordinary("12341234"));
        assertFalse(OrdinaryUserIds.ordinary("12344321"));
        assertFalse(OrdinaryUserIds.ordinary("11112222"));
        assertFalse(OrdinaryUserIds.ordinary("10000000"));
        assertFalse(OrdinaryUserIds.ordinary("25000000"));
        assertFalse(OrdinaryUserIds.ordinary("20209999"));
        assertFalse(OrdinaryUserIds.ordinary("50001234"));
        assertFalse(OrdinaryUserIds.ordinary("01234567"));
        assertTrue(OrdinaryUserIds.ordinary("37261948"));
        assertTrue(OrdinaryUserIds.ordinary("25000001"));
    }
}
