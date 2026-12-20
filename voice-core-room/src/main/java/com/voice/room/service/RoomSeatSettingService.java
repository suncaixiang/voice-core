package com.voice.room.service;

import com.voice.room.model.command.RoomSessionCommand;

/**
 * 独立修改房间麦位设置。
 *
 * @author scx
 */
public interface RoomSeatSettingService {
    /** 修改麦位数量。 */
    void updateSeatCount(RoomSessionCommand operator, Integer value);
    /** 修改上麦方式。 */
    void updateSeatMode(RoomSessionCommand operator, String value);
    /** 修改排麦方式。 */
    void updateQueueMode(RoomSessionCommand operator, String value);
}
