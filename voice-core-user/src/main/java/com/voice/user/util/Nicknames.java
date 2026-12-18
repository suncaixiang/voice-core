package com.voice.user.util;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

import java.text.BreakIterator;
import java.util.Locale;

/**
 * 昵称按用户原文的可见字符计 4 到 30 个，去掉首尾空白。长度先判断，屏蔽词由调用方再替换。
 *
 * @author scx
 */
public final class Nicknames {
    private static final int MIN_LENGTH = 4;
    private static final int MAX_LENGTH = 30;

    private Nicknames() {
    }

    /**
     * 校验必填昵称。按用户去掉首尾空白后的原文计数。
     *
     * @param raw 用户提交的昵称
     * @return 去掉首尾空白后的原文
     */
    public static String require(String raw) {
        // 必填昵称空白和长度不合规是同一条错误，不单独区分。
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "昵称需要4到30个字符");
        }
        String nickname = raw.strip();
        int count = graphemes(nickname);
        // 长度按可见字符，不能用码元数把表情算成多个。
        if (count < MIN_LENGTH || count > MAX_LENGTH) {
            throw new BizException(ErrorCode.BAD_REQUEST, "昵称需要4到30个字符");
        }
        return nickname;
    }

    /**
     * 校验可选昵称。太短、太长或空白时返回空，不抛错。
     *
     * @param raw 平台提供的昵称
     * @return 去掉首尾空白后的原文。不能用时为空
     */
    public static String optional(String raw) {
        // 平台没给昵称时不报错，调用方再生成游客名。
        if (raw == null) {
            return null;
        }
        String nickname = raw.strip();
        int count = graphemes(nickname);
        // 平台昵称不合规就丢掉，不把过短或过长的名字写进账号。
        if (count < MIN_LENGTH || count > MAX_LENGTH) {
            return null;
        }
        return nickname;
    }

    /**
     * 按用户可见字符计数。一个表情算一个。
     *
     * @param value 已去掉首尾空白的文本
     * @return 可见字符数
     */
    public static int graphemes(String value) {
        BreakIterator iterator = BreakIterator.getCharacterInstance(Locale.ROOT);
        iterator.setText(value);
        int count = 0;
        int start = iterator.first();
        for (int end = iterator.next(); end != BreakIterator.DONE; start = end, end = iterator.next()) {
            // 相邻边界重合的空段不计，避免把零宽边界算成一个字符。
            if (end > start) {
                count++;
            }
        }
        return count;
    }
}
