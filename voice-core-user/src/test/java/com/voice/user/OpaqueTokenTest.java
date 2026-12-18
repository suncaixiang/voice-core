package com.voice.user;

import com.voice.user.manager.LoginSessions;
import com.voice.infrastructure.config.VoiceProperties;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author scx
 */
class OpaqueTokenTest {
    @Test
    void tokensAreIndependent256BitValues() {
        SecureRandom random = new SecureRandom();
        String first = LoginSessions.newToken(random);
        String second = LoginSessions.newToken(random);
        assertTrue(LoginSessions.acceptable(first));
        assertTrue(LoginSessions.acceptable(second));
        assertEquals(43, first.length());
        assertNotEquals(first, second);
        assertFalse(first.contains("+"));
        assertFalse(first.contains("/"));
        assertFalse(first.contains("="));
        assertFalse(LoginSessions.acceptable(first + "x"));
        assertFalse(LoginSessions.acceptable("not a token"));
    }

    @Test
    void hashIsSha256AndNotTheToken() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", LoginSessions.hash("abc"));
        String token = LoginSessions.newToken(new SecureRandom());
        assertNotEquals(token, LoginSessions.hash(token));
    }

    @Test
    void durationsComeFromConfiguration() {
        VoiceProperties.Token token = new VoiceProperties().getSecurity().getToken();
        assertEquals(Duration.ofMinutes(30), token.getAccessTokenTtl());
        assertEquals(Duration.ofDays(30), token.getRefreshTokenTtl());
        assertEquals(Duration.ofDays(30), token.getSessionTtl());
        assertEquals(Duration.ofSeconds(120), token.getAccessTokenGracePeriod());
        assertEquals(Duration.ofMinutes(5), token.getRenewalInterval());
        assertEquals("auth:app:", token.getRedisKeyPrefix());
        assertEquals("auth:admin:", token.getAdminRedisKeyPrefix());
        assertTrue(token.isRefreshReplayDetection());
    }
}
