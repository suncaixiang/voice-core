package com.voice.infrastructure.agora;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 缺配置时不能调声网。
 *
 * @author scx
 */
class AgoraChatPropertiesTest {
    @Test
    void defaultIsNotReady() {
        assertFalse(new AgoraChatProperties().ready());
    }

    @Test
    void needsAllFields() {
        AgoraChatProperties properties = new AgoraChatProperties();
        properties.setAppId("970ca35de60c44645bbae8a215061b33");
        properties.setAppCertificate("5cfd2fd1955d9d202b0abdd182c0e3ea");
        assertFalse(properties.ready());
        properties.setRestHost("a41.chat.agora.io");
        assertTrue(properties.ready());
    }
}
