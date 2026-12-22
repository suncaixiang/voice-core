package com.voice.user.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 举报对象类型。
 *
 * @author scx
 */
@Getter
@RequiredArgsConstructor
public enum ReportTargetType {
    /** 用户及个人资料。 */
    USER("用户及个人资料"),
    /** 动态。 */
    MOMENT("动态"),
    /** 评论及回复。 */
    MOMENT_COMMENT("评论及回复"),
    /** 语聊房。 */
    ROOM("语聊房"),
    /** 房间公屏消息。 */
    ROOM_MESSAGE("房间公屏消息"),
    /** 私聊消息。 */
    PRIVATE_MESSAGE("私聊消息");

    /** 中文名称。 */
    private final String label;
}
