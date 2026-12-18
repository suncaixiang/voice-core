package com.voice.config.enums;

/**
 * 屏蔽词类型。只给管理后台区分来源，判断文本时两类一起查。
 *
 * @author scx
 */
public enum SensitiveWordType {
    /** 阿语词。 */
    ARABIC,
    /** 英语词。判断文本时和阿语词一起查。 */
    ENGLISH
}
