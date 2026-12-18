package com.voice.user.util;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 8 位普通用户 ID。靓号和运营预留号段不分配。
 * 相同字母表示同一数字，不同字母表示不同数字。A 到 H 的连续字母表示连续数字，正序或逆序都可以。
 *
 * @author scx
 */
public final class OrdinaryUserIds {
    private static final int MIN = 25_000_001;
    private static final int MAX_EXCLUSIVE = 100_000_000;
    private static final String[] RESERVED_PREFIXES = {"1000", "2020", "5000", "6000", "7000", "8000", "9000"};
    private static final String[] PATTERNS = {
            "AAAAAAAA",
            "ABCDEFGH",
            "AAAAAAAB",
            "AAAAAABB",
            "AAAAABBB",
            "AAAABBBB",
            "AAABBBBB",
            "AABBBBBB",
            "ABABABAB",
            "ABABCDCD",
            "ABCDABCD",
            "ABCDDCBA",
            "AABBCCDD",
            "ABCABCAB",
            "XYXYXYXY",
            "XXXXYYYY",
            "XXXXXYYY",
            "XXXYYYZZ",
            "AAAABBXX",
            "AAABBBXX",
            "XXXAAAYY",
            "AABBCCXX",
            "ABABABXX",
            "AAABCDCD",
            "AAAABCDE",
            "ABCDABAB"
    };

    private OrdinaryUserIds() {
    }

    public static boolean ordinary(String id) {
        // 普通号固定 8 位且不能以 0 开头，短号和前导零都不进可分配池。
        if (id == null || !id.matches("[1-9]\\d{7}")) {
            return false;
        }
        int value = Integer.parseInt(id);
        // 25000001 之前留给运营，不分配给普通用户。
        if (value < MIN) {
            return false;
        }
        for (String prefix : RESERVED_PREFIXES) {
            // 这些号段整段预留，命中前缀就不再看靓号形态。
            if (id.startsWith(prefix)) {
                return false;
            }
        }
        for (String pattern : PATTERNS) {
            // 连号、回文和重复段不分配，避免用户拿到靓号。
            if (matches(id, pattern)) {
                return false;
            }
        }
        return true;
    }

    public static String random() {
        int value = ThreadLocalRandom.current().nextInt(MIN, MAX_EXCLUSIVE);
        return Integer.toString(value);
    }

    static boolean matches(String id, String pattern) {
        int[] bound = new int[128];
        for (int i = 0; i < bound.length; i++) {
            // -1 表示这个字母还没绑数字。0 是合法数字，不能拿来表示未绑定。
            bound[i] = -1;
        }
        boolean[] used = new boolean[10];
        int runDirection = 0;
        for (int i = 0; i < pattern.length(); i++) {
            char letter = pattern.charAt(i);
            int digit = id.charAt(i) - '0';
            if (bound[letter] == -1) {
                // 不同字母必须是不同数字，这个数字不能已经被别的字母占用。
                if (used[digit]) {
                    return false;
                }
                bound[letter] = digit;
                used[digit] = true;
            } else if (bound[letter] != digit) {
                // 同一字母必须始终是同一个数字。
                return false;
            }
            if (i == 0 || letter < 'A' || letter > 'H') {
                // 只有 A 到 H 的连续字母才要求数字连续，其它字母只要求同字同数。
                runDirection = 0;
                continue;
            }
            char previous = pattern.charAt(i - 1);
            if (previous < 'A' || previous > 'H' || letter != previous + 1) {
                // 字母没接着上一格递增，连续段在这里断开。
                runDirection = 0;
                continue;
            }
            int delta = digit - bound[previous];
            if (delta != 1 && delta != -1) {
                // 连续字母必须对应相邻数字，正序或逆序都可以，跳号不行。
                return false;
            }
            if (runDirection == 0) {
                // 这一段的方向以第一对相邻数字为准，后面必须跟同一方向。
                runDirection = delta;
            } else if (delta != runDirection) {
                // 同一段里不能先升后降。
                return false;
            }
        }
        return true;
    }
}
