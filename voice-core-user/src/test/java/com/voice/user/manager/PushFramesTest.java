package com.voice.user.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.user.enums.OutboxFrameType;
import com.voice.user.enums.RedDotType;
import com.voice.user.model.RedDotSnapshot;
import com.voice.user.enums.UserRelationStatus;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 出站帧 type 小写，版本写成字符串。
 *
 * @author scx
 */
class PushFramesTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void redDotVersionsAreStrings() throws Exception {
        String raw = PushFrames.redDotChanged(json, List.of(RedDotSnapshot.of(RedDotType.FOLLOWER, 3L, 1L)));
        JsonNode node = json.readTree(raw);
        assertEquals(OutboxFrameType.RED_DOT_CHANGED.wire(), node.get("type").asText());
        JsonNode item = node.get("redDots").get(0);
        assertEquals("FOLLOWER", item.get("type").asText());
        assertTrue(item.get("hasRedDot").asBoolean());
        assertEquals("3", item.get("latestVersion").asText());
        assertEquals("1", item.get("readVersion").asText());
        assertEquals(2, item.get("unreadCount").asInt());
    }

    @Test
    void relationFramesCarryPeerUserId() throws Exception {
        JsonNode followed = json.readTree(PushFrames.userFollowed(json, "37261948", UserRelationStatus.FOLLOWED));
        assertEquals(OutboxFrameType.USER_FOLLOWED.wire(), followed.get("type").asText());
        assertEquals("37261948", followed.get("userId").asText());
        assertEquals(2, followed.get("relationStatus").asInt());
        JsonNode changed = json.readTree(PushFrames.userRelationChanged(json, "37261948", UserRelationStatus.FRIEND));
        assertEquals(OutboxFrameType.USER_RELATION_CHANGED.wire(), changed.get("type").asText());
        assertEquals(3, changed.get("relationStatus").asInt());
    }
}
