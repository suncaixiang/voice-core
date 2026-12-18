package com.voice.room.service;

import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageResult;
import com.voice.room.dataobject.RoomBackgroundDO;
import com.voice.room.model.RoomAdminQuery;
import com.voice.room.model.RoomBackgroundQuery;
import com.voice.room.model.RoomListQuery;
import com.voice.room.model.RoomView;
import com.voice.room.model.command.CreateRoomCommand;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.model.command.RoomBackgroundCommand;

import java.util.List;

/**
 * 语音房资料、解散，以及运营背景图库。
 *
 * @author scx
 */
public interface RoomService {
    /**
     * 创建房间。客户端封面必填且须审核；后台代建封面可空。已上传的封面未过审时返回默认封面。
     *
     * @param command 房主、名称、封面、可选背景和简介
     * @return 新建的房间
     */
    RoomView create(CreateRoomCommand command);

    /**
     * 首页和发现页共用的未解散房间列表。按创建顺序倒序，保留空房，返回公开封面、在线人数和头像。
     *
     * @param query 可选国家二位代码、游标和条数
     * @return 一页
     */
    PageResult<RoomView> list(RoomListQuery query);

    /** 随机展示已有成员确认进房且心跳有效的房间，刷新首页重新选取起点。 */
    PageResult<RoomView> online(RoomListQuery query);

    /**
     * 后台房间分页。含已解散。封面键按库存原样返回。
     *
     * @param query 房主、状态和分页
     * @return 当前页
     */
    OffsetPage<RoomView> page(RoomAdminQuery query);

    /**
     * 房主仅能解散已确认进入的当前房间。
     *
     * @param operator 房主的当前房间会话
     */
    void dissolve(RoomSessionCommand operator);

    /**
     * 后台解散一间仍有效的房间。
     *
     * @param roomNo 7 位房间号
     */
    void dissolveByRoomNo(String roomNo);

    /**
     * 房主改国家后，同步其下所有房间，含已解散。国家为空则不写。
     *
     * @param ownerUserId 房主 8 位用户号
     * @param countryCode 国家 ISO alpha2
     */
    void syncOwnerCountry(String ownerUserId, String countryCode);

    /** 房主或管理员从启用中的图库为当前房间选择背景图。 */
    void setBackground(RoomSessionCommand operator, String backgroundKey);

    /**
     * 启用中的背景图。按 sort、主键从小到大。
     *
     * @return 图库
     */
    List<RoomBackgroundDO> listEnabledBackgrounds();

    /**
     * 背景图库分页。含停用。
     *
     * @param query 启用状态和分页
     * @return 当前页
     */
    OffsetPage<RoomBackgroundDO> pageBackgrounds(RoomBackgroundQuery query);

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
