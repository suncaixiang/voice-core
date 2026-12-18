package com.voice.room.util;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.util.Nicknames;

/**
 * 房间名称。按用户原文的可见字符计 4 到 30 个，去掉首尾空白。长度先判断，屏蔽词由调用方再替换。
 *
 * @author scx
 */
public final class RoomNames {
    /** 最短可见字符数。 */
    private static final int MIN_LENGTH = 4;
    /** 最长可见字符数。 */
    private static final int MAX_LENGTH = 30;

    private RoomNames() {
    }

    /**
     * 校验必填房间名。
     *
     * @param raw 用户提交的名称
     * @return 去掉首尾空白后的原文
     */
    public static String require(String raw) {
        // 空名称和长度不够用同一句提示，避免客户端区分两种失败。
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "房间名称需要4到30个字符");
        }
        String name = raw.strip();
        // 表情和组合字符按用户看到的一个字计，不能按 UTF-16 长度。
        int count = Nicknames.graphemes(name);
        if (count < MIN_LENGTH || count > MAX_LENGTH) {
            throw new BizException(ErrorCode.BAD_REQUEST, "房间名称需要4到30个字符");
        }
        return name;
    }
}
