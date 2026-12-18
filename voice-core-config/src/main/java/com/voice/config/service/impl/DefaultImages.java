package com.voice.config.service.impl;

import com.voice.config.dataobject.UserSettingDO;
import com.voice.infrastructure.media.ImageScene;

import java.util.Locale;

/**
 * 按场景和性别选出默认图。
 *
 * @author scx
 */
final class DefaultImages {
    private DefaultImages() {
    }

    /**
     * 头像按性别取。男、女以外，以及没有性别时，用不愿透露的那张。背景图和动态图不区分性别。
     *
     * @param row    用户设置。没有这一行时为空
     * @param scene  图片场景
     * @param gender 性别，见 {@code Gender}
     * @return 对象键。这个场景没有默认图时为空
     */
    static String key(UserSettingDO row, ImageScene scene, String gender) {
        // 没有设置行或场景时没有默认图可给，调用方按空处理。
        if (row == null || scene == null) {
            return null;
        }
        // 头像按性别分三张，背景和动态各自独立配置。
        return switch (scene) {
            case AVATAR -> avatar(row, gender);
            case BACKGROUND -> text(row.getDefaultBackgroundKey());
            case MOMENT -> text(row.getDefaultMomentKey());
            default -> null;
        };
    }

    /**
     * 按性别取默认头像。无法识别的性别和不愿意透露用同一张。
     */
    private static String avatar(UserSettingDO row, String gender) {
        String value = gender == null ? "" : gender.strip().toUpperCase(Locale.ROOT);
        // 无法识别的性别和不愿意透露共用一张，避免男或女的图被用错。
        return switch (value) {
            case "MALE" -> text(row.getDefaultAvatarMaleKey());
            case "FEMALE" -> text(row.getDefaultAvatarFemaleKey());
            default -> text(row.getDefaultAvatarUndisclosedKey());
        };
    }

    /**
     * 空白对象键当成没有配置。
     */
    private static String text(String key) {
        // 没配这张图时返回空，不能把空白键交给客户端去拉。
        if (key == null || key.isBlank()) {
            return null;
        }
        return key.strip();
    }
}
