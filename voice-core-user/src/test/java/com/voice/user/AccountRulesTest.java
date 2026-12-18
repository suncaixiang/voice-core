package com.voice.user;

import com.voice.common.error.BizException;
import com.voice.user.util.Ages;
import com.voice.user.util.Introductions;
import com.voice.user.util.GuestNames;
import com.voice.user.util.Nicknames;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author scx
 */
class AccountRulesTest {
    @Test
    void ageUsesTheGivenDay() {
        LocalDate today = LocalDate.of(2026, 12, 4);
        assertTrue(Ages.adult("2008-12-04", today));
        assertTrue(Ages.adult("2008-12-03", today));
        assertFalse(Ages.adult("2008-12-05", today));
    }

    /** 周岁与成年判断共用日期边界，历史无效生日不影响展示其他用户。 */
    @Test
    void displayAgeHandlesBirthdayAndMissingProfile() {
        var today = LocalDate.of(2026, 2, 28);
        assertEquals(18, Ages.years("2008-02-29", today));
        assertEquals(17, Ages.years("2008-03-01", today));
        assertNull(Ages.years(null, today));
        assertNull(Ages.years("bad", today));
        assertNull(Ages.years("2027-01-01", today));
    }

    @Test
    void nicknameUsesVisibleCharacters() {
        assertEquals("abcd", Nicknames.require("  abcd  "));
        assertEquals(4, Nicknames.graphemes("🙂🙂🙂🙂"));
        assertThrows(BizException.class, () -> Nicknames.require("abc"));
        assertThrows(BizException.class, () -> Nicknames.require("🙂🙂🙂"));
    }

    @Test
    void introductionAllowsTwoHundredCharacters() {
        assertNull(Introductions.limit("  "));
        assertEquals("hello", Introductions.limit("  hello  "));
        assertEquals(200, Nicknames.graphemes(Introductions.limit("a".repeat(200))));
        assertThrows(BizException.class, () -> Introductions.limit("a".repeat(201)));
    }

    @Test
    void guestNameUsesFourOrFiveLetters() {
        for (int i = 0; i < 20; i++) {
            assertTrue(GuestNames.next().matches("Guest[A-Z][a-z]{3,4}"));
        }
    }
}
