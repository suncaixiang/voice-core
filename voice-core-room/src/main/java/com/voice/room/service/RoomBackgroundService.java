package com.voice.room.service;

import com.voice.common.api.OffsetPage;
import com.voice.room.model.RoomBackgroundView;
import com.voice.room.model.RoomBackgroundQuery;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.model.command.RoomBackgroundCommand;

import java.util.List;

/**
 * 管理房间背景图库和当前房间背景选择。
 *
 * @author scx
 */
public interface RoomBackgroundService {
    /** 校验创建房间时选择的背景图并返回已启用的对象键。 */
    String requireEnabledKey(String backgroundKey);

    /** 房主或管理员从启用中的图库为当前房间选择背景图。 */
    void setBackground(RoomSessionCommand operator, String backgroundKey);

    /**
     * 启用中的背景图。按 sort、主键从小到大。
     *
     * @return 图库
     */
    List<RoomBackgroundView> listEnabledBackgrounds();

    /**
     * 背景图库分页。含停用。
     *
     * @param query 启用状态和分页
     * @return 当前页
     */
    OffsetPage<RoomBackgroundView> pageBackgrounds(RoomBackgroundQuery query);

    /**
     * 新增一条背景。对象键须是已上传的运营图。不提供删除。
     *
     * @param command 名称、对象键、启用和排序
     * @return 新主键
     */
    long createBackground(RoomBackgroundCommand command);

    /**
     * 修改一条背景。对象键为空时保留原来的图。
     *
     * @param id      主键
     * @param command 要写入的字段
     */
    void updateBackground(long id, RoomBackgroundCommand command);
}
