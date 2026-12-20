package com.voice.room.service;

import com.voice.common.api.PageResult;
import com.voice.room.model.view.RoomBlacklistView;
import com.voice.room.model.command.RoomSessionCommand;

/**
 * 管理房间黑名单。
 *
 * @author scx
 */
public interface RoomBlacklistService {
    /** 拉黑在房成员，房主可以同时撤销管理员。 */
    void add(RoomSessionCommand operator, String user);
    /** 解除拉黑，不恢复管理员或原会话。 */
    void remove(RoomSessionCommand operator, String user);
    /** 按拉黑记录倒序分页，批量获取被拉黑者资料。 */
    PageResult<RoomBlacklistView> list(RoomSessionCommand operator, String cursor, Integer size);
}
