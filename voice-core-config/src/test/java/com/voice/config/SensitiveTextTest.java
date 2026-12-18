package com.voice.config;

import com.voice.config.util.SensitiveText;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * @author scx
 */
class SensitiveTextTest {
    @Test
    void blockedWordBecomesStars() {
        List<String> words = List.of("垃圾话", "bad");
        assertEquals("hello **", SensitiveText.mask("hello bad", words));
        assertEquals("Hello **", SensitiveText.mask("Hello BAD", words));
        assertEquals("你好 **", SensitiveText.mask("你好 垃圾话", words));
        assertEquals("你好垃圾话", SensitiveText.mask("你好垃圾话", words));
        assertEquals("**", SensitiveText.mask("bad", words));
        assertEquals("abcx", SensitiveText.mask("abcx", List.of("abc", "ab")));
        assertEquals("Classic", SensitiveText.mask("Classic", List.of("ass")));
        assertEquals("Essex", SensitiveText.mask("Essex", List.of("sex")));
        assertEquals("hello **", SensitiveText.mask("hello sex", List.of("sex", "sexy")));
        assertEquals("**", SensitiveText.mask("sexy", List.of("sexy", "sex")));
        assertEquals("big tits", SensitiveText.mask("big tits", List.of("tit")));
        assertEquals("see ** now", SensitiveText.mask("see big tits now", List.of("big tits", "tit")));
        assertEquals("a**b", SensitiveText.mask("a👅b", List.of("👅")));
        assertEquals("الكس", SensitiveText.mask("الكس", List.of("كس")));
        assertEquals("**", SensitiveText.mask("كس", List.of("كس")));
        assertEquals("ok", SensitiveText.mask("ok", List.of()));
    }
}
