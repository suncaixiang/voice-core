package com.voice.user.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voice.common.text.JsonUtils;
import com.voice.user.enums.MomentStatus;
import com.voice.user.enums.OutboxFrameType;
import com.voice.user.model.RedDotSnapshot;
import com.voice.user.enums.UserRelationStatus;

import java.util.List;

/**
 * 拼出站 JSON 帧。版本字段写成字符串。
 *
 * @author scx
 */
public final class PushFrames {
    private PushFrames() {
    }

    /** 只发送动态编号与审核后的帖级状态，客户端据此刷新或提示失败。 */
    public static String momentPublishResult(ObjectMapper json, long momentId, MomentStatus status) {
        ObjectNode frame = json.createObjectNode();
        frame.put("type", OutboxFrameType.MOMENT_PUBLISH_RESULT.wire());
        ObjectNode data = frame.putObject("data");
        data.put("momentId", momentId);
        data.put("status", status.name());
        return JsonUtils.write(json, frame);
    }

    /**
     * 红点变化。
     */
    public static String redDotChanged(ObjectMapper json, List<RedDotSnapshot> dots) {
        ObjectNode frame = json.createObjectNode();
        frame.put("type", OutboxFrameType.RED_DOT_CHANGED.wire());
        ArrayNode items = frame.putArray("redDots");
        for (RedDotSnapshot dot : dots) {
            ObjectNode item = items.addObject();
            item.put("type", dot.getType().name());
            item.put("hasRedDot", dot.hasRedDot());
            // 版本可能超过 JS 安全整数，按字符串下发。
            item.put("latestVersion", Long.toString(dot.getLatestVersion()));
            item.put("readVersion", Long.toString(dot.getReadVersion()));
            item.put("unreadCount", dot.unreadCount());
        }
        return JsonUtils.write(json, frame);
    }

    /**
     * 有人关注了接收人。
     */
    public static String userFollowed(ObjectMapper json, String fromUserId, UserRelationStatus status) {
        ObjectNode frame = json.createObjectNode();
        frame.put("type", OutboxFrameType.USER_FOLLOWED.wire());
        frame.put("userId", fromUserId);
        frame.put("relationStatus", status.code());
        return JsonUtils.write(json, frame);
    }

    /**
     * 两人关系变化。userId 是对方的 8 位号。
     */
    public static String userRelationChanged(ObjectMapper json, String peerUserId, UserRelationStatus status) {
        ObjectNode frame = json.createObjectNode();
        frame.put("type", OutboxFrameType.USER_RELATION_CHANGED.wire());
        frame.put("userId", peerUserId);
        frame.put("relationStatus", status.code());
        return JsonUtils.write(json, frame);
    }
}
