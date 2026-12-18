package com.voice.user.util;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 动态正文、评论和图片数量。长度按字素计，屏蔽词由调用方再替换。
 *
 * @author scx
 */
public final class MomentTexts {
    /** 正文最长字素数。 */
    public static final int CONTENT_MAX = 2000;
    /** 评论最长字素数。 */
    public static final int COMMENT_MAX = 500;
    /** 一条动态最多图片张数。 */
    public static final int IMAGE_MAX = 9;

    private MomentTexts() {
    }

    /**
     * 校验可选正文。空白当成没有正文。
     *
     * @param raw 用户提交的正文
     * @return 去掉首尾空白后的原文。空白时为空
     */
    public static String content(String raw) {
        // 空白正文按没有正文，动态可以只发图。
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.strip();
        // 超长按字素拒绝，组合表情不能靠码元数钻过上限。
        if (Nicknames.graphemes(value) > CONTENT_MAX) {
            throw new BizException(ErrorCode.BAD_REQUEST, "动态最多2000个字符");
        }
        return value;
    }

    /**
     * 校验必填评论。空白拒绝。
     *
     * @param raw 用户提交的评论
     * @return 去掉首尾空白后的原文
     */
    public static String comment(String raw) {
        // 评论必填，空白不能落成一条空评论。
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请填写评论");
        }
        String value = raw.strip();
        // 超长按字素拒绝，和正文同一套计数。
        if (Nicknames.graphemes(value) > COMMENT_MAX) {
            throw new BizException(ErrorCode.BAD_REQUEST, "评论最多500个字符");
        }
        return value;
    }

    /**
     * 整理对象键。去掉空白项，拒绝重复和超过 9 张。
     *
     * @param objectKeys 用户提交的对象键
     * @return 去空白后的对象键，保持提交顺序
     */
    public static List<String> objectKeys(List<String> objectKeys) {
        if (objectKeys == null || objectKeys.isEmpty()) {
            return List.of();
        }
        // LinkedHashSet 去重并保住提交顺序，sort 按这个顺序写 0 到 8。
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String raw : objectKeys) {
            addKey(unique, raw);
        }
        if (unique.size() > IMAGE_MAX) {
            throw new BizException(ErrorCode.BAD_REQUEST, "最多上传9张图片");
        }
        return new ArrayList<>(unique);
    }

    /**
     * 去掉空白后写入集合。空白或重复时拒绝。
     */
    private static void addKey(LinkedHashSet<String> unique, String raw) {
        // 空键对不上对象存储里的图，不能进动态。
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片不正确");
        }
        // add 失败说明同一张图提交了两次。
        if (!unique.add(raw.strip())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片不能重复");
        }
    }
}
