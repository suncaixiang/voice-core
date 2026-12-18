package com.voice.config.model.command;

import lombok.Data;

/**
 * 新建或修改一条屏蔽词。
 *
 * @author scx
 */
@Data
public class SensitiveWordCommand {
    /** ARABIC 或 ENGLISH。 */
    private String wordType;
    /** 屏蔽词原文。 */
    private String word;
}
