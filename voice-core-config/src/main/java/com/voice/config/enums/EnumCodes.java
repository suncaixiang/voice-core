package com.voice.config.enums;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

import java.util.Locale;

/**
 * 按名称解析枚举，不区分大小写。空白和未知值都拒绝。
 *
 * @author scx
 */
final class EnumCodes {
    private EnumCodes() {
    }

    /**
     * 把文本收成枚举常量。
     *
     * @param type    枚举类型
     * @param raw     原始文本
     * @param message 不合格时的说明
     * @param <T>     枚举
     * @return 匹配到的常量
     */
    static <T extends Enum<T>> T parse(Class<T> type, String raw, String message) {
        // 空白不能落到某个枚举上，和未知值用同一句说明拒绝。
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, message);
        }
        String text = raw.strip().toUpperCase(Locale.ROOT);
        // 只认枚举常量名。先转成大写，避免 HOME 和 home 配出不同结果。
        for (T value : type.getEnumConstants()) {
            if (value.name().equals(text)) {
                return value;
            }
        }
        // 没有同名常量时按参数错误拒绝，不返回空让调用方漏判。
        throw new BizException(ErrorCode.BAD_REQUEST, message);
    }
}
