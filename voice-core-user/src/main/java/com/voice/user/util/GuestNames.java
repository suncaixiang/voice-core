package com.voice.user.util;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 游客昵称：Guest 加 4 到 5 个英文字母，首字母大写。
 *
 * @author scx
 */
public final class GuestNames {
    private GuestNames() {
    }

    public static String next() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        // 4 位和 5 位都合格，两种长度各一半，游客名不要固定位数。
        int length = random.nextBoolean() ? 4 : 5;
        StringBuilder suffix = new StringBuilder(length);
        // 首字母必须大写，不能和后面的小写用同一个字符范围。
        suffix.append((char) ('A' + random.nextInt(26)));
        // 首字母已经写过，从第二位起补小写。
        for (int i = 1; i < length; i++) {
            suffix.append((char) ('a' + random.nextInt(26)));
        }
        return "Guest" + suffix;
    }
}
