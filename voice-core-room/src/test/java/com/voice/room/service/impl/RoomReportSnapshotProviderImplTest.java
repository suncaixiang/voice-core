package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.model.RoomSetting;
import com.voice.room.service.RoomSettingService;
import com.voice.user.service.MediaResourceService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 房间举报的公开封面和已解散房间限制。
 *
 * @author scx
 */
class RoomReportSnapshotProviderImplTest {
    /** 非公开的原封面不能出现在快照。 */
    @Test
    void capturesOnlyPublicCover() {
        var rooms = mock(RoomInfoMapper.class);
        var provider = new RoomReportSnapshotProviderImpl();
        var settings = mock(RoomSettingService.class);
        var defaults = new RoomSetting();
        defaults.setDefaultRoomCoverKey("default");
        when(settings.cached()).thenReturn(defaults);
        ReflectionTestUtils.setField(provider, "rooms", rooms);
        ReflectionTestUtils.setField(provider, "settings", settings);
        ReflectionTestUtils.setField(provider, "resources", mock(MediaResourceService.class));
        var row = new RoomInfoDO();
        row.setRoomNo("0123456");
        row.setStatus("ACTIVE");
        row.setRoomName("Happy");
        row.setCoverKey("pending");
        row.setOwnerUserId("12345678");
        row.setAnnouncement("欢迎");
        when(rooms.getByRoomNo(row.getRoomNo())).thenReturn(row);
        var snapshot = provider.snapshot(row.getRoomNo());
        assertEquals("default", snapshot.getCoverKey());
        assertEquals("Happy", snapshot.getName());
        assertEquals("欢迎", snapshot.getAnnouncement());
        assertEquals("12345678", snapshot.getOwnerUserId());
        row.setStatus("DISSOLVED");
        assertThrows(BizException.class, () -> provider.snapshot("0123456"));
        assertThrows(BizException.class, () -> provider.requireActive("0123456"));
    }
}
