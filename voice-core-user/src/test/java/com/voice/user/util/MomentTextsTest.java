package com.voice.user.util;

import com.voice.common.error.BizException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 动态正文、评论和图片数量。
 *
 * @author scx
 */
class MomentTextsTest {
    @Test
    void contentAllowsTwoThousandCharactersAndTreatsBlankAsEmpty() {
        assertNull(MomentTexts.content("  "));
        assertEquals("hello", MomentTexts.content("  hello  "));
        assertEquals(2000, MomentTexts.content("a".repeat(2000)).length());
        assertThrows(BizException.class, () -> MomentTexts.content("a".repeat(2001)));
    }

    @Test
    void commentRejectsBlankAndCapsAtFiveHundred() {
        assertThrows(BizException.class, () -> MomentTexts.comment("  "));
        assertEquals("hi", MomentTexts.comment("  hi  "));
        assertEquals(500, MomentTexts.comment("b".repeat(500)).length());
        assertThrows(BizException.class, () -> MomentTexts.comment("b".repeat(501)));
    }

    @Test
    void objectKeysRejectBlankDuplicateAndMoreThanNine() {
        assertTrue(MomentTexts.objectKeys(null).isEmpty());
        assertEquals(List.of("moment/a.jpg"), MomentTexts.objectKeys(List.of(" moment/a.jpg ")));
        assertThrows(BizException.class, () -> MomentTexts.objectKeys(List.of("a", "a")));
        assertThrows(BizException.class, () -> MomentTexts.objectKeys(List.of("")));
        assertThrows(BizException.class, () -> MomentTexts.objectKeys(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10")));
    }
}
