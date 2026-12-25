package com.voice.user.util;

import com.voice.infrastructure.media.ImageScene;

/**
 * 资料里的图片键。空串表示清掉，不传表示保留。
 *
 * @author scx
 */
public final class ProfileImages {
    private ProfileImages() {
    }

    /** 旧账号列可能保存过运营默认图，展示时按最新配置选取，默认图不作为用户编辑键。 */
    public static String publicKey(String key) {
        return key == null || key.isBlank() || key.startsWith(ImageScene.ADMIN.directory() + "/") ? null : key;
    }

    /**
     * 计算保存后的对象键。
     *
     * @param current   当前键
     * @param requested 本次提交。null 表示不改
     * @return 要保存的键。清掉时为空
     */
    public static String resolve(String current, String requested) {
        // null 表示这次没改这张图，沿用当前键。
        if (requested == null) {
            return current;
        }
        // 空串是明确清掉，不能 strip 后再存回空串。
        if (requested.isBlank()) {
            return null;
        }
        return requested.strip();
    }

    /**
     * 对象键是否发生变化。
     *
     * @param current 当前键
     * @param next    要保存的键
     * @return 变化时为 true
     */
    public static boolean changed(String current, String next) {
        String left = current == null ? "" : current;
        String right = next == null ? "" : next;
        return !left.equals(right);
    }
}
