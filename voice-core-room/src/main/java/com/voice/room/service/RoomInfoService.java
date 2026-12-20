package com.voice.room.service;

import com.voice.room.model.command.RoomInfoCommand;
import com.voice.room.model.command.RoomSessionCommand;

/**
 * 更新房间基础资料。
 *
 * @author scx
 */
public interface RoomInfoService {
    /** 全量保存，未填写的可选字段清空。 */
    void update(RoomSessionCommand operator, RoomInfoCommand command);
}
