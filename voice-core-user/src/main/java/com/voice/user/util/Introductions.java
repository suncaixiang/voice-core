package com.voice.user.util;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

/**
 * 简介。按用户原文去掉首尾空白后最多 200 个可见字符。长度先判断，屏蔽词由调用方再替换。
 *
 * @author scx
 */
public final class Introductions {
    private static final int MAX_LENGTH = 200;

    private Introductions() {
    }

    /**
     * 校验用户提交的简介原文。空白返回空。
     *
     * @param raw 用户提交的简介
     * @return 去掉首尾空白后的原文。空白时为空
     */
    public static String limit(String raw) {
        // 空白简介按没填，不把空串写进资料。
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.strip();
        // 按可见字符计，一个表情不能占多个名额被放行。
        if (Nicknames.graphemes(value) > MAX_LENGTH) {
            throw new BizException(ErrorCode.BAD_REQUEST, "简介最多200个字符");
        }
        return value;
    }
}
