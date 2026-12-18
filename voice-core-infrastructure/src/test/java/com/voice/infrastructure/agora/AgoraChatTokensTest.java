package com.voice.infrastructure.agora;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Base64;
import java.util.zip.Inflater;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Chat Token 签发。不访问声网。
 *
 * @author scx
 */
class AgoraChatTokensTest {
    @Test
    void userTokenDiffersFromAppToken() {
        AgoraChatProperties properties = ready();
        String user = AgoraChatTokens.userToken(properties, "u100001", Duration.ofHours(1));
        String app = AgoraChatTokens.appToken(properties);
        assertTrue(user.startsWith("007"));
        assertTrue(app.startsWith("007"));
        assertNotEquals(user, app);
    }

    /**
     * 解压后前两个字节是签名长度。漏掉长度时声网返回坏 Token。
     */
    @Test
    void appTokenDeclaresSignatureLength() throws Exception {
        byte[] packed = inflate(Base64.getDecoder().decode(AgoraChatTokens.appToken(ready()).substring(3)));
        int length = (packed[0] & 0xff) | ((packed[1] & 0xff) << 8);
        assertEquals(32, length);
    }

    @Test
    void secondsClampToOneDay() {
        assertEquals(86400, AgoraChatTokens.seconds(Duration.ofDays(2)));
        assertEquals(86400, AgoraChatTokens.seconds(null));
        assertEquals(1, AgoraChatTokens.seconds(Duration.ofMillis(500)));
        assertEquals(3600, AgoraChatTokens.seconds(Duration.ofHours(1)));
    }

    private static byte[] inflate(byte[] data) throws Exception {
        Inflater inflater = new Inflater();
        inflater.setInput(data);
        byte[] out = new byte[512];
        int size = inflater.inflate(out);
        inflater.end();
        byte[] packed = new byte[size];
        System.arraycopy(out, 0, packed, 0, size);
        return packed;
    }

    private static AgoraChatProperties ready() {
        AgoraChatProperties properties = new AgoraChatProperties();
        properties.setAppId("970ca35de60c44645bbae8a215061b33");
        properties.setAppCertificate("5cfd2fd1955d9d202b0abdd182c0e3ea");
        properties.setRestHost("a41.chat.agora.io");
        return properties;
    }
}
