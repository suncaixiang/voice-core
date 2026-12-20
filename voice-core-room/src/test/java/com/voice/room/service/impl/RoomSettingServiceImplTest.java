package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.infrastructure.media.ImageScene;
import com.voice.infrastructure.redis.RedisObjectCache;
import com.voice.room.dao.RoomSettingMapper;
import com.voice.room.model.RoomSetting;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.service.MediaResourceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 检查全局房间设置的业务边界、封面来源及缓存更新。
 *
 * @author scx
 */
class RoomSettingServiceImplTest {
    /** 有效的运营封面键。 */
    private static final String COVER = "admin/20261217/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png";
    /** 模拟单行配置。 */
    private final RoomSettingMapper mapper = mock(RoomSettingMapper.class);
    /** 模拟媒体归属查询。 */
    private final MediaResourceService resources = mock(MediaResourceService.class);
    /** 房间配置的共享缓存。 */
    private final RedisObjectCache cache = mock(RedisObjectCache.class);
    /** 保留实际校验逻辑。 */
    private final RoomSettingServiceImpl service = new RoomSettingServiceImpl();
    /** 基准合法参数。 */
    private final RoomSetting input = new RoomSetting();

    /** 装配独立配置，防止不同测试的校验项互相影响。 */
    @BeforeEach
    void prepare() {
        ReflectionTestUtils.setField(service, "settings", mapper);
        ReflectionTestUtils.setField(service, "resources", resources);
        ReflectionTestUtils.setField(service, "cache", cache);
        input.setAdminLimit(10);
        input.setDefaultSeatMode("QUEUE");
        input.setDefaultQueueMode("MANUAL");
        input.setDefaultSeatCount(12);
        input.setDefaultRoomCoverKey(COVER);
    }

    /** 读取配置时保留固定主键和数据库记录的两个时间。 */
    @Test
    void retainsIdAndTimestamps() {
        LocalDateTime created = LocalDateTime.of(2026, 12, 17, 9, 0);
        LocalDateTime modified = created.plusHours(1);
        input.setId(1L);
        input.setCreated(created);
        input.setModified(modified);
        when(mapper.getSingleton()).thenReturn(input);

        RoomSetting setting = service.get();
        assertEquals(1L, setting.getId());
        assertEquals(created, setting.getCreated());
        assertEquals(modified, setting.getModified());
    }

    /** 超出范围时不能保存，两个模式的枚举值也不能混用。 */
    @Test
    void rejectsInvalidDefaults() {
        for (int limit : List.of(0, -1)) {
            input.setAdminLimit(limit);
            assertThrows(BizException.class, () -> service.update(input));
        }
        input.setAdminLimit(1);
        input.setDefaultSeatCount(null);
        assertThrows(BizException.class, () -> service.update(input));
        input.setDefaultSeatCount(8);
        assertThrows(BizException.class, () -> service.update(input));
        input.setDefaultSeatCount(24);
        input.setDefaultQueueMode("FREE");
        assertThrows(BizException.class, () -> service.update(input));
        input.setDefaultQueueMode("AUTO");
        input.setDefaultSeatMode("AUTO");
        assertThrows(BizException.class, () -> service.update(input));
        verifyNoInteractions(mapper, cache);
    }

    /** 用户上传、未登记或空白封面都不能挂到运营设置。 */
    @Test
    void rejectsMissingAndUnregisteredCovers() {
        for (String key : List.of(" ", COVER.replace("admin/", "room-cover/"), COVER)) {
            input.setDefaultRoomCoverKey(key);
            assertThrows(BizException.class, () -> service.update(input));
        }
        verifyNoInteractions(mapper, cache);
    }

    /** 全部合法麦位数均可保存，运营填写的管理员名额原样写入。 */
    @ParameterizedTest
    @ValueSource(ints = {2, 6, 12, 24})
    void savesAndInvalidates(int seats) {
        input.setAdminLimit(200);
        input.setDefaultSeatCount(seats);
        input.setDefaultRoomCoverKey(" " + COVER + " ");
        when(resources.find(ImageScene.ADMIN, COVER)).thenReturn(new MediaResourceDO());
        var before = new RoomSetting();
        before.setAdminLimit(8);
        before.setDefaultSeatMode("QUEUE");
        when(mapper.lockSingleton()).thenReturn(before);
        when(mapper.update(input)).thenReturn(1);
        input.setDefaultSeatMode(null);
        var change = service.update(input);
        org.junit.jupiter.api.Assertions.assertEquals(8, change.before().getAdminLimit());
        org.junit.jupiter.api.Assertions.assertEquals("QUEUE", change.after().getDefaultSeatMode());
        assertEquals(200, input.getAdminLimit());
        assertEquals(seats, input.getDefaultSeatCount());
        assertEquals(COVER, input.getDefaultRoomCoverKey());
        verify(mapper).update(input);
        verify(cache).clear("config:room-setting");
    }
}
