package com.voice.user.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

/**
 * 举报入口与对象类型映射。
 *
 * @author scx
 */
@Getter
@RequiredArgsConstructor
public enum ReportSource {
    /** 动态卡片。 */
    MOMENT_CARD("动态卡片", ReportTargetType.MOMENT),
    /** 评论及回复。 */
    MOMENT_COMMENT("评论及回复", ReportTargetType.MOMENT_COMMENT),
    /** 房间菜单。 */
    ROOM_MENU("房间菜单", ReportTargetType.ROOM),
    /** 房间用户资料卡。 */
    ROOM_USER_CARD("房间用户资料卡", ReportTargetType.USER),
    /** 房间公屏消息。 */
    ROOM_MESSAGE("房间公屏消息", ReportTargetType.ROOM_MESSAGE),
    /** 个人主页。 */
    USER_PROFILE("个人主页", ReportTargetType.USER),
    /** 私聊用户。 */
    PRIVATE_CHAT_USER("私聊用户", ReportTargetType.USER),
    /** 私聊消息。 */
    PRIVATE_MESSAGE("私聊消息", ReportTargetType.PRIVATE_MESSAGE);

    /** 中文名称。 */
    private final String label;
    /** 由入口唯一确定的举报对象。 */
    private final ReportTargetType targetType;

    /** 仅接受协议定义的编码，未知值按参数错误处理。 */
    public static ReportSource parse(String value) {
        for (ReportSource item : values()) {
            if (item.name().equals(value)) {
                return item;
            }
        }
        throw new BizException(ErrorCode.BAD_REQUEST, "请选择正确的举报入口");
    }
}
