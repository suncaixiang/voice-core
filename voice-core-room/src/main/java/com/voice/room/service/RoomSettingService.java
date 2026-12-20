package com.voice.room.service;

import com.voice.config.model.ConfigChange;
import com.voice.room.model.RoomSetting;

/**
 * 统一管理房间默认图、管理员名额及创建房间时的麦位设置。
 *
 * @author scx
 */
public interface RoomSettingService {
    /** 读取数据库中的最新设置，供运营编辑和管理员任命使用。 */
    RoomSetting get();

    /** 建房和房间卡片使用同一份缓存。 */
    RoomSetting cached();

    /** 校验配置和封面归属，保存后使所有实例的缓存失效。 */
    ConfigChange<RoomSetting> update(RoomSetting setting);
}
