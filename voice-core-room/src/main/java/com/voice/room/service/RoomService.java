package com.voice.room.service;

import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageResult;
import com.voice.room.model.RoomAdminQuery;
import com.voice.room.model.RoomListQuery;
import com.voice.room.model.RoomOwnership;
import com.voice.room.model.RoomView;
import com.voice.room.model.command.CreateRoomCommand;


/**
 * 语音房创建、资料查询和解散。
 *
 * @author scx
 */
public interface RoomService {
    /**
     * 客户端创建房间。封面必填，未过审时返回默认封面。
     *
     * @param command 房主、名称、封面、可选背景和简介
     * @return 新建的房间
     */
    RoomView create(CreateRoomCommand command);

    /** 运营代建允许不传封面，操作人来自后台认证上下文。 */
    RoomView createByAdmin(CreateRoomCommand command, long adminId);

    /** 按当前登录人的用户号查询建房历史和名下有效房间，不依赖进房会话。 */
    RoomOwnership mine(String ownerUserId);

    /** 个人主页 Track 优先返回对方所在房间，其次是名下有效房间，都没有时返回空。 */
    String track(String viewer, String userId);

    /** 按七位房间号查询未解散房间的公开资料。 */
    RoomView detail(String roomNo, String viewerId);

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
     * 后台房间分页包含已解散房间，封面按公开规则展示。
     *
     * @param query 房主、状态和分页
     * @return 当前页
     */
    OffsetPage<RoomView> page(RoomAdminQuery query);

    /**
     * 后台解散一间仍有效的房间。
     *
     * @param roomNo 7 位房间号
     */
    void dissolveByRoomNo(String roomNo, long adminId);

    /**
     * 房主改国家后，同步其下所有房间，含已解散。国家为空则不写。
     *
     * @param ownerUserId 房主 8 位用户号
     * @param countryCode 国家 ISO alpha2
     */
    void syncOwnerCountry(String ownerUserId, String countryCode);
}
