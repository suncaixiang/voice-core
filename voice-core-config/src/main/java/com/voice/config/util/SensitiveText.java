package com.voice.config.util;

import java.util.List;

/**
 * 把文本里的完整屏蔽词换成 **。夹在更长单词里的短词不算。长词优先。
 *
 * @author scx
 */
public final class SensitiveText {
    private static final String MASK = "**";

    private SensitiveText() {
    }

    /**
     * 从左到右替换。同一位置有多个完整词能命中时，用最长的那个。
     *
     * @param text 原文
     * @param words 已按长度从长到短排好的屏蔽词
     * @return 替换后的文本。原文为空时原样返回
     */
    public static String mask(String text, List<String> words) {
        // 没有原文或词库时不替换，避免把 null 收成空串。
        if (text == null || text.isEmpty() || words == null || words.isEmpty()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        int index = 0;
        int length = text.length();
        // 从左到右走，命中后跳过整个词，避免长词被短词拆开再匹配。
        while (index < length) {
            int boundary = endOfCurrentWord(text, index);
            // 当前位置已经在字母词中间，整段抄过去，短词不能从词中间开始替换。
            if (boundary > index) {
                out.append(text, index, boundary);
                index = boundary;
                continue;
            }
            String hit = longestAt(text, index, words);
            // 这个位置没有完整词，原字符保留。
            if (hit == null) {
                out.append(text.charAt(index));
                index++;
                continue;
            }
            out.append(MASK);
            index += hit.length();
        }
        return out.toString();
    }

    /**
     * 已经在词中间时返回这个词的结束位置。字母词对不上，调用方直接抄过去。
     */
    private static int endOfCurrentWord(String text, int index) {
        // 词首或前一个不是词字符时，当前位置可以开始匹配。
        if (index == 0 || !isWordChar(text.charAt(index - 1)) || !isWordChar(text.charAt(index))) {
            return index;
        }
        int next = index + 1;
        int length = text.length();
        // 已经开始的词一次性跳完，避免从中间再命中短词。
        while (next < length && isWordChar(text.charAt(next))) {
            next++;
        }
        return next;
    }

    /**
     * 在当前位置找最长的完整词。前后不能还连着字母或数字。纯表情没有这个限制。
     */
    private static String longestAt(String text, int index, List<String> words) {
        int rest = text.length() - index;
        // 词已按长度从长到短排过，先命中的就是当前位置最长的完整词。
        for (String word : words) {
            int size = word == null ? 0 : word.length();
            // 空词和比剩余文本更长的词不可能命中。
            if (size == 0 || size > rest) {
                continue;
            }
            // 忽略大小写，但必须是完整词，夹在更长单词里的不算。
            if (text.regionMatches(true, index, word, 0, size) && whole(text, index, size)) {
                return word;
            }
        }
        return null;
    }

    /**
     * 命中片段本身没有字母和数字时，出现即替换。否则前后必须是边界。
     */
    private static boolean whole(String text, int start, int length) {
        // 纯表情和符号没有词边界，出现即替换。
        if (!hasWordChar(text, start, length)) {
            return true;
        }
        // 前面还连着字母或数字，说明命中的是更长单词的一段。
        if (start > 0 && isWordChar(text.charAt(start - 1))) {
            return false;
        }
        int end = start + length;
        // 后面还连着字母或数字也不算完整词。
        return end >= text.length() || !isWordChar(text.charAt(end));
    }

    private static boolean hasWordChar(String text, int start, int length) {
        // 用来区分纯表情和含字母的词，含字母的才要求边界。
        for (int i = start; i < start + length; i++) {
            if (isWordChar(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 字母和数字算在词里面。空格、标点把词分开。
     */
    private static boolean isWordChar(char value) {
        return Character.isLetterOrDigit(value);
    }
}
