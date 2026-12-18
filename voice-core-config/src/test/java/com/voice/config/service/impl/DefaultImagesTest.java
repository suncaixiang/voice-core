package com.voice.config.service.impl;

import com.voice.config.dataobject.UserSettingDO;
import com.voice.infrastructure.media.ImageScene;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 默认图按性别和场景选取。
 *
 * @author scx
 */
class DefaultImagesTest {
    @Test
    void avatarFollowsGenderAndBlankGenderUsesUndisclosed() {
        UserSettingDO row = images();
        assertEquals("admin/20261208/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png", DefaultImages.key(row, ImageScene.AVATAR, "male"));
        assertEquals("admin/20261208/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb.png", DefaultImages.key(row, ImageScene.AVATAR, "FEMALE"));
        assertEquals("admin/20261208/cccccccccccccccccccccccccccccccc.png", DefaultImages.key(row, ImageScene.AVATAR, "undisclosed"));
        assertEquals("admin/20261208/cccccccccccccccccccccccccccccccc.png", DefaultImages.key(row, ImageScene.AVATAR, null));
        assertEquals("admin/20261208/cccccccccccccccccccccccccccccccc.png", DefaultImages.key(row, ImageScene.AVATAR, " "));
    }

    @Test
    void backgroundAndMomentIgnoreGender() {
        UserSettingDO row = images();
        assertEquals("admin/20261208/dddddddddddddddddddddddddddddddd.png", DefaultImages.key(row, ImageScene.BACKGROUND, "MALE"));
        assertEquals("admin/20261208/eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee.png", DefaultImages.key(row, ImageScene.MOMENT, "FEMALE"));
        assertNull(DefaultImages.key(row, ImageScene.ADMIN, "MALE"));
        assertNull(DefaultImages.key(null, ImageScene.AVATAR, "MALE"));
    }

    private static UserSettingDO images() {
        UserSettingDO row = new UserSettingDO();
        row.setDefaultAvatarMaleKey(" admin/20261208/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png ");
        row.setDefaultAvatarFemaleKey("admin/20261208/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb.png");
        row.setDefaultAvatarUndisclosedKey("admin/20261208/cccccccccccccccccccccccccccccccc.png");
        row.setDefaultBackgroundKey("admin/20261208/dddddddddddddddddddddddddddddddd.png");
        row.setDefaultMomentKey("admin/20261208/eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee.png");
        return row;
    }
}
