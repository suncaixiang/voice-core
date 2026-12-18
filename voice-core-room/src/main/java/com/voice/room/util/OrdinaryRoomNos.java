package com.voice.room.util;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 7 位房间号。靓号和保留前缀不分配。
 * 相同字母表示同一数字，不同字母表示不同数字。A 到 G 的连续字母表示连续数字，正序或逆序都可以。
 *
 * @author scx
 */
public final class OrdinaryRoomNos {
    /** 最小 7 位房间号。 */
    private static final int MIN = 1_000_000;
    /** 随机上界，不含。 */
    private static final int MAX_EXCLUSIVE = 10_000_000;
    /** 运营预留前缀。 */
    private static final String[] RESERVED_PREFIXES = {
            "1000", "1111", "1234", "2020", "5000", "6000", "7000", "8000", "8888", "9000", "9999"
    };
    /** 靓号形态。 */
    private static final String[] PATTERNS = {
            "AAAAAAA",
            "ABCDEFG",
            "AAAAAAB",
            "AAAAABB",
            "AAAABBB",
            "AAABBBB",
            "AABBBBB",
            "ABABABA",
            "ABCABCA",
            "ABCDCBA",
            "AABBCCA",
            "AAABBCC",
            "ABABABC",
            "AAAABCD"
    };

    private OrdinaryRoomNos() {
    }

    /**
     * 是否可作为普通房间号。
     *
     * @param roomNo 7 位号
     * @return 可用时为 true
     */
    public static boolean ordinary(String roomNo) {
        // 前导 0 和不是 7 位的号不能进普通池。
        if (roomNo == null || !roomNo.matches("[1-9]\\d{6}")) {
            return false;
        }
        int value = Integer.parseInt(roomNo);
        // 房间号从 1000000 起，更小的留给别的号段。
        if (value < MIN) {
            return false;
        }
        // 这些前缀留给运营发号，随机分配不能占用。
        for (String prefix : RESERVED_PREFIXES) {
            if (roomNo.startsWith(prefix)) {
                return false;
            }
        }
        // 豹子、顺子这类靓号不进普通池。
        for (String pattern : PATTERNS) {
            if (matches(roomNo, pattern)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 随机一个 7 位数字。调用方再判断是否普通号、是否已占用。
     *
     * @return 7 位数字字符串
     */
    public static String random() {
        return Integer.toString(ThreadLocalRandom.current().nextInt(MIN, MAX_EXCLUSIVE));
    }

    /**
     * 房间号是否符合这个形态模板。
     *
     * @param roomNo  7 位号
     * @param pattern 形态
     * @return 符合时为 true
     */
    static boolean matches(String roomNo, String pattern) {
        int[] bound = new int[128];
        // 0 到 9 都是合法数字，未绑定的字母用 -1，不能拿 0 当空。
        for (int i = 0; i < bound.length; i++) {
            bound[i] = -1;
        }
        boolean[] used = new boolean[10];
        int runDirection = 0;
        for (int i = 0; i < pattern.length(); i++) {
            char letter = pattern.charAt(i);
            int digit = roomNo.charAt(i) - '0';
            // 这个字母第一次出现，数字不能已经被别的字母占用。
            if (bound[letter] == -1) {
                if (used[digit]) {
                    return false;
                }
                bound[letter] = digit;
                used[digit] = true;
            } else if (bound[letter] != digit) {
                // 同一字母必须始终是同一个数字。
                return false;
            }
            // 顺子只认 A 到 G 的相邻字母。第一位和模板外的字母重新起一段。
            if (i == 0 || letter < 'A' || letter > 'G') {
                runDirection = 0;
                continue;
            }
            char previous = pattern.charAt(i - 1);
            // 字母没挨着就不是同一段顺子，方向不能沿用上一段。
            if (previous < 'A' || previous > 'G' || letter != previous + 1) {
                runDirection = 0;
                continue;
            }
            int delta = digit - bound[previous];
            // 顺子只能差 1，正序或逆序都可以，跳号不算。
            if (delta != 1 && delta != -1) {
                return false;
            }
            // 同一段顺子不能中途改方向。
            if (runDirection == 0) {
                runDirection = delta;
            } else if (delta != runDirection) {
                return false;
            }
        }
        return true;
    }
}
