package com.voice.room.service.impl;

import com.voice.room.enums.RoomInfoField;
import com.voice.room.enums.RoomOperationType;
import com.voice.room.service.RoomBackgroundService;
import com.voice.room.service.RoomSessionService;
import com.voice.room.service.RoomLifecycleService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.common.api.CursorPages;
import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageQuery;
import com.voice.common.api.PageResult;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.common.text.CursorCodec;
import com.voice.room.service.RoomSettingService;
import com.voice.room.model.RoomSetting;
import com.voice.config.service.SensitiveWordService;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomAccessType;
import com.voice.room.enums.RoomStatus;
import com.voice.room.model.RoomAdminQuery;
import com.voice.room.model.RoomListQuery;
import com.voice.room.model.RoomView;
import com.voice.room.model.command.CreateRoomCommand;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.enums.RoomRole;
import com.voice.room.service.RoomService;
import com.voice.room.util.OrdinaryRoomNos;
import com.voice.room.util.RoomFilters;
import com.voice.room.util.RoomViews;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.MediaReviewService;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 创建和解散房间、查询详情、客户端列表和后台分页。
 *
 * @author scx
 */
@Service
public class RoomServiceImpl implements RoomService {
    /** 只推送真正发生变动的公开字段。 */
    @jakarta.annotation.Resource
    private RoomEventPublisher publisher;
    /** 与本次写入同事务保存变更记录 */
    @jakarta.annotation.Resource
    private RoomOperationLogService history;
    /** 核对详情查看人的封面编辑权限 */
    @jakarta.annotation.Resource
    private com.voice.room.dao.RoomAdminMapper admins;
    /** 分配房间号的重试次数。 */
    private static final int ROOM_NO_ATTEMPTS = 20;

    /** 解散前校验当前房主的会话。 */
    @Resource
    private RoomSessionService sessions;
    /** 解散后负责清理和补偿。 */
    @Resource
    private RoomLifecycleService lifecycle;
    /** 客户端列表共用的封面和在线成员展示。 */
    @Resource
    private RoomCardSupport cards;
    /** 随机在线房间独立分页，不改变普通列表的顺序及空房展示。 */
    @Resource
    private OnlineRoomListSupport onlineRooms;
    /** 房间资料。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 背景图库。 */
    @Resource
    private RoomBackgroundService backgrounds;
    /** 房主账号。 */
    @Resource
    private UserAccountMapper accounts;
    /** 封面和运营图。 */
    @Resource
    private MediaResourceService resources;
    /** 建房默认值及审核期间的替代封面。 */
    @Resource
    private RoomSettingService settings;
    /** 封面审核。 */
    @Resource
    private MediaReviewService reviews;
    /** 房间名和简介里的屏蔽词。 */
    @Resource
    private SensitiveWordService sensitiveWords;

    /** 客户端只允许首次建房，封面必填。 */
    @Override
    public RoomView create(CreateRoomCommand command) {
        var owner = RoomOwnerSupport.requireOwner(accounts, command);
        if (rooms.countByOwner(owner.getUserId()) > 0) {
            throw new BizException(ErrorCode.ROOM_EXISTS);
        }
        var info = new RoomInfoSupport(resources, sensitiveWords);
        var cover = info.requireUploadedCover(command.getCoverKey());
        var defaults = settings.cached();
        var row = saveRoom(owner, command, cover, info, defaults);
        history.record(row, owner.getUserId(), RoomOperationType.CREATE, null, creationData(row));
        return RoomViews.of(row, defaults.getDefaultRoomCoverKey());
    }

    /** 运营可为已解散房间的用户代建。操作账号单独传入，不能由客户端请求指定。 */
    @Override
    public RoomView createByAdmin(CreateRoomCommand command, long adminId) {
        var owner = RoomOwnerSupport.requireOwnerForAdmin(accounts, command);
        if (rooms.countActiveByOwner(owner.getUserId()) > 0) {
            throw new BizException(ErrorCode.ROOM_EXISTS);
        }
        var info = new RoomInfoSupport(resources, sensitiveWords);
        var cover = StringUtils.hasText(command.getCoverKey()) ? info.requireUploadedCover(command.getCoverKey()) : null;
        var defaults = settings.cached();
        var row = saveRoom(owner, command, cover, info, defaults);
        history.admin(row.getRoomNo(), adminId, RoomOperationType.CREATE, creationData(row));
        return RoomViews.of(row, cover == null ? null : defaults.getDefaultRoomCoverKey());
    }

    /** 创建记录只保留名称及房主，避免写入审核凭证。 */
    private static java.util.Map<String, String> creationData(RoomInfoDO row) {
        return java.util.Map.of(RoomInfoField.ROOM_NAME.getField(), row.getRoomName(), "ownerUserId", row.getOwnerUserId());
    }

    @Override
    public RoomView detail(String roomNo, String viewerId) {
        RoomInfoDO row = rooms.getByRoomNo(roomNo);
        // 已解散的房间仍保留数据库记录，房外查询统一按不存在处理。
        if (row == null || !RoomStatus.ACTIVE.matches(row.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        // 复用客户端封面审核规则，基础资料查询不依赖在房成员快照。
        RoomView view = RoomViews.forApp(resources, settings, List.of(row)).getFirst();
        // 原图未公开时，只有房主和管理员能取回编辑所需的原始键。
        if (row.getCoverKey() != null && (row.getCoverKey().equals(view.getCoverKey())
                || row.getOwnerUserId().equals(viewerId) || admins.canEdit(roomNo, viewerId))) {
            view.setDetailCoverKey(row.getCoverKey());
        }
        return view;
    }

    /**
     * 首页和发现页可筛选房间所属国家，保留没有成员的房间。
     */
    @Override
    public PageResult<RoomView> list(RoomListQuery query) {
        RoomListQuery condition = query == null ? new RoomListQuery() : query;
        int pageSize = CursorPages.size(condition.getSize());
        CursorCodec.Cursor cursor = CursorPages.decode(condition.getCursor());
        String countryCode = RoomFilters.countryFilter(condition.getCountryCode());
        // 先在数据库筛选再多取一条，避免跨国房间挤占本页名额，导致游标提前结束。
        List<RoomInfoDO> rows = rooms.listBeforeId(countryCode, CursorPages.id(cursor), CursorPages.fetchSize(pageSize));
        List<RoomInfoDO> page = CursorPages.pageRows(rows, pageSize);
        List<RoomView> items = cards.list(page);
        return CursorPages.page(rows.size(), pageSize, page, RoomInfoDO::getCreated, RoomInfoDO::getId, items);
    }

    @Override
    public PageResult<RoomView> online(RoomListQuery query) {
        return onlineRooms.list(query);
    }

    /**
     * 后台分页。含已解散，封面键不按审核状态过滤。
     */
    @Override
    public OffsetPage<RoomView> page(RoomAdminQuery query) {
        // 后台可以不带筛选，缺省看全部，含已解散。
        RoomAdminQuery condition = query == null ? new RoomAdminQuery() : query;
        int pageNo = PageQuery.page(condition.getPage());
        int pageSize = PageQuery.size(condition.getSize());
        RoomAdminQuery filter = new RoomAdminQuery();
        filter.setOwnerUserId(RoomFilters.blankToNull(condition.getOwnerUserId()));
        filter.setStatus(RoomFilters.statusFilter(condition.getStatus()));
        Page<RoomInfoDO> result = rooms.page(new Page<>(pageNo, pageSize), filter);
        List<RoomInfoDO> records = result.getRecords();
        List<RoomView> items = new ArrayList<>();
        // 后台要看未过审的封面，这里不按审核状态把键滤掉。
        for (RoomInfoDO row : records) {
            items.add(RoomViews.of(row, row.getCoverKey()));
        }
        return new OffsetPage<>(items, result.getTotal(), pageNo, pageSize);
    }

    /**
     * 房主解散当前未解散的房间。
     */
    @Override
    public void dissolve(RoomSessionCommand operator) {
        RoomInfoDO row = requireOwnedRoom(operator.roomNo(), operator.userId());
        // 等待房间行锁期间可能已经离房或切房，写入前再核对原会话。
        if (sessions.requireSession(operator).roomRole() != RoomRole.OWNER) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
        dissolveActive(row);
        history.record(row, operator.userId(), RoomOperationType.DISSOLVE, null, null);
    }

    /**
     * 后台解散一间仍有效的房间。
     */
    @Override
    public void dissolveByRoomNo(String roomNo, long adminId) {
        RoomInfoDO row = rooms.getByRoomNo(roomNo);
        // 房间号不存在时不能把解散写成成功。
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        dissolveActive(row);
        history.admin(roomNo, adminId, RoomOperationType.DISSOLVE, null);
    }

    /**
     * 房主改国家后，同步其下所有房间。
     */
    @Override
    public void syncOwnerCountry(String ownerUserId, String countryCode) {
        // 房主或国家缺一截时不能把房间国家写成空。
        if (ownerUserId == null || ownerUserId.isBlank() || countryCode == null || countryCode.isBlank()) {
            return;
        }
        // 锁定原值再同步，避免把重复写入作为一次房间资料变化。
        for (RoomInfoDO room : rooms.activeByOwner(ownerUserId)) {
            if (!countryCode.equals(room.getCountryCode())) {
                history.recordField(room, ownerUserId, RoomOperationType.UPDATE_COUNTRY,
                        RoomInfoField.COUNTRY_CODE, room.getCountryCode(), countryCode);
                publisher.changed(room.getRoomNo(), RoomInfoField.COUNTRY_CODE);
            }
        }
        rooms.updateCountryByOwner(ownerUserId, countryCode);
    }

    /**
     * 保存新房资料及初始麦位设置，提交后启动封面机器审核。
     */
    private RoomInfoDO saveRoom(UserAccountDO owner, CreateRoomCommand command, MediaResourceDO cover,
            RoomInfoSupport info, RoomSetting defaults) {
        RoomInfoDO row = new RoomInfoDO();
        row.setRoomNo(allocateRoomNo());
        row.setOwnerUserId(owner.getUserId());
        row.setRoomName(info.name(command.getRoomName()));
        row.setCoverKey(cover == null ? null : cover.getObjectKey());
        // 建房允许不选背景，客户端此时使用默认图。
        if (StringUtils.hasText(command.getBackgroundKey())) {
            row.setBackgroundKey(backgrounds.requireEnabledKey(command.getBackgroundKey()));
        }
        row.setIntroduction(info.introduction(command.getIntroduction()));
        row.setAnnouncement(info.announcement(command.getAnnouncement()));
        row.setCountryCode(RoomOwnerSupport.country(owner.getCountryCode()));
        row.setAccessType(RoomAccessType.OPEN.name());
        row.setSeatCount(defaults.getDefaultSeatCount());
        row.setSeatMode(defaults.getDefaultSeatMode());
        row.setQueueMode(defaults.getDefaultQueueMode());
        row.setStatus(RoomStatus.ACTIVE.name());
        LocalDateTime now = AppClock.now();
        row.setCreated(now);
        row.setModified(now);
        insertRoom(row);
        if (cover != null) {
            reviews.runMachine(List.of(reviews.open(cover)));
        }
        return row;
    }

    /**
     * 确认是房主自己的房间。
     */
    private RoomInfoDO requireOwnedRoom(String roomNo, String ownerUserId) {
        RoomFilters.requireText(roomNo);
        RoomFilters.requireText(ownerUserId);
        RoomInfoDO row = rooms.lock(roomNo.strip());
        RoomAccessPolicy.requireOwner(row, ownerUserId.strip());
        return row;
    }

    /**
     * 把仍有效的房间写成已解散。
     */
    private void dissolveActive(RoomInfoDO row) {
        // 条件更新碰不到未解散的行，说明并发下已经解散过，不能再报成功。
        if (rooms.dissolve(row.getRoomNo(), AppClock.now()) == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "房间已解散");
        }
        lifecycle.close(row.getRoomNo());
    }

    /**
     * 分配 7 位房间号。用尽重试次数就让客户端稍后再试。
     */
    private String allocateRoomNo() {
        // 随机号可能撞上靓号、保留前缀或已占用的号，换一个再试。
        for (int i = 0; i < ROOM_NO_ATTEMPTS; i++) {
            String roomNo = OrdinaryRoomNos.random();
            if (OrdinaryRoomNos.ordinary(roomNo) && rooms.countByRoomNo(roomNo) == 0) {
                return roomNo;
            }
        }
        throw new BizException(ErrorCode.BUSY);
    }

    /**
     * 房号碰撞则换号再插。
     */
    private void insertRoom(RoomInfoDO row) {
        // 换号再插也有上限，避免房号耗尽时一直撞唯一键。
        for (int i = 0; i < ROOM_NO_ATTEMPTS; i++) {
            try {
                rooms.insert(row);
                return;
            } catch (DuplicateKeyException ignored) {
                // 唯一键在检查和插入之间仍可能被别的请求抢走，换号再插。
                row.setRoomNo(allocateRoomNo());
            }
        }
        throw new BizException(ErrorCode.BUSY);
    }
}
