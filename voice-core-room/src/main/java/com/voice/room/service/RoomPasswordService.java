package com.voice.room.service;

import com.voice.room.model.command.RoomSessionCommand;

/**
 * 房主与管理员设置、修改和取消房间密码。
 *
 * @author scx
 */
public interface RoomPasswordService {
    /** 当前房主或管理员设置、替换密码。 */
    void setPassword(RoomSessionCommand operator, String password);

    /** 当前房主或管理员恢复公开准入。 */
    void removePassword(RoomSessionCommand operator);
}
