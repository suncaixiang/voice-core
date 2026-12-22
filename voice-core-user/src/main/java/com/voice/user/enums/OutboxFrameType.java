package com.voice.user.enums;

import java.util.Locale;

/**
 * 出站帧 type。线上仍是小写字符串，和 WebSocket 协议一致。
 *
 * @author scx
 */
public enum OutboxFrameType {
    /** 红点变化。 */
    RED_DOT_CHANGED,
    /** 两人关系变化。 */
    USER_RELATION_CHANGED,
    /** 有人关注了接收人。 */
    USER_FOLLOWED,
    /** 动态发布结果。 */
    MOMENT_PUBLISH_RESULT,
    /** 仅下发给举报人的受理回执。 */
    REPORT_RECEIVED;

    /**
     * 协议和 Outbox 里的 type，例如 red_dot_changed。
     */
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
