package com.voice.user.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

/**
 * 当前支持的被举报消息类型。
 *
 * @author scx
 */
@Getter
@RequiredArgsConstructor
public enum ReportMessageType {
    /** 文本消息。 */
    TEXT("文本消息"),
    /** 图片消息。 */
    IMAGE("图片消息");

    /** 中文名称。 */
    private final String label;

    /** 仅接受协议定义的编码，未知值按参数错误处理。 */
    public static ReportMessageType parse(String value) {
        for (ReportMessageType item : values()) {
            if (item.name().equals(value)) {
                return item;
            }
        }
        throw new BizException(ErrorCode.BAD_REQUEST, "请选择正确的消息类型");
    }
}
