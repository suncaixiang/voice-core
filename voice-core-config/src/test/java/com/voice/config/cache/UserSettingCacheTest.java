package com.voice.config.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.text.JsonUtils;
import com.voice.config.dataobject.UserSettingDO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用户设置按写入的 JSON 读出。旧的按行拼接不能当成完整配置。
 *
 * @author scx
 */
class UserSettingCacheTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void roundTripKeepsLimitsAndDefaultImages() {
        UserSettingDO row = new UserSettingDO();
        row.setDeviceRegisterLimit(5);
        row.setIpRegisterLimit(10);
        row.setDefaultBackgroundKey("admin/20261208/dddddddddddddddddddddddddddddddd.png");
        row.setDefaultMomentKey("admin/20261208/eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee.png");
        row.setDefaultAvatarMaleKey("admin/20261208/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png");
        row.setDefaultAvatarFemaleKey("admin/20261208/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb.png");
        row.setDefaultAvatarUndisclosedKey("admin/20261208/cccccccccccccccccccccccccccccccc.png");
        row.setFollowingLimit(1000);
        row.setFriendLimit(500);

        String encoded = JsonUtils.write(json, row);
        UserSettingDO decoded = JsonUtils.readOrNull(json, encoded, UserSettingDO.class);

        assertTrue(encoded.startsWith("{"));
        assertEquals(5, decoded.getDeviceRegisterLimit());
        assertEquals(10, decoded.getIpRegisterLimit());
        assertEquals(1000, decoded.getFollowingLimit());
        assertEquals(500, decoded.getFriendLimit());
        assertEquals(row.getDefaultBackgroundKey(), decoded.getDefaultBackgroundKey());
        assertEquals(row.getDefaultMomentKey(), decoded.getDefaultMomentKey());
        assertEquals(row.getDefaultAvatarMaleKey(), decoded.getDefaultAvatarMaleKey());
        assertEquals(row.getDefaultAvatarFemaleKey(), decoded.getDefaultAvatarFemaleKey());
        assertEquals(row.getDefaultAvatarUndisclosedKey(), decoded.getDefaultAvatarUndisclosedKey());
    }

    @Test
    void blankImageStaysBlankAndOldLineCacheIsEmpty() {
        UserSettingDO row = new UserSettingDO();
        row.setDeviceRegisterLimit(5);
        row.setIpRegisterLimit(10);

        UserSettingDO decoded = JsonUtils.readOrNull(json, JsonUtils.write(json, row), UserSettingDO.class);

        assertNull(decoded.getDefaultAvatarMaleKey());
        assertNull(decoded.getDefaultBackgroundKey());
        assertNull(JsonUtils.readOrNull(json, "5\n10", UserSettingDO.class));
    }
}
