package com.voice.room.service.impl;

import com.voice.user.service.UserBlacklistService;
import com.voice.room.enums.RoomInfoField;
import com.voice.room.enums.RoomOperationType;
import com.voice.room.service.RoomBackgroundService;
import com.voice.room.dao.RoomDissolveRequestMapper;
import com.voice.room.enums.RoomDissolveReviewStatus;
import org.springframework.transaction.annotation.Transactional;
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
import com.voice.room.model.RoomOwnership;
import com.voice.room.model.RoomView;
import com.voice.room.model.command.CreateRoomCommand;
import com.voice.room.service.RoomService;
import com.voice.room.util.OrdinaryRoomNos;
import com.voice.room.util.RoomFilters;
import com.voice.room.util.RoomViews;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.enums.AccountStatus;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.service.MediaResourceService;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 创建和解散房间、查询详情、客户端列表和后台分页。
 *
 * @author scx
 */
@Service
public class RoomServiceImpl implements RoomService {
    /** 房主个人拉黑及房间名单准入。 */
    @jakarta.annotation.Resource
    private RoomBlacklistStore admission;

    /** 个人拉黑与双向互动权限。 */
    @jakarta.annotation.Resource
    private UserBlacklistService blacklist;

    /** 只推送真正发生变动的公开字段。 */
    @jakarta.annotation.Resource
    private RoomEventPublisher publisher;
    /** 与本次写入同事务保存变更记录 */
    @jakarta.annotation.Resource
    private RoomOperationLogService history;
    /** 分配房间号的重试次数。 */
    private static final int ROOM_NO_ATTEMPTS = 20;

    /** 房主查看申请状态，后台直接解散时同步结束申请。 */
    @Resource
    private RoomDissolveRequestMapper dissolveRequests;
    /** 解散后负责清理和补偿。 */
    @Resource
    private RoomLifecycleService lifecycle;
    /** 个人主页查询目标用户已确认的在房状态。 */
    @Resource
    private RoomSnapshots snapshots;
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
    /** 建房与个人主页查询使用的账号资料。 */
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
    private RoomCoverWriter covers;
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
        var row = saveRoom(owner, command, cover, info, defaults, owner.getUserId());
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
        var row = saveRoom(owner, command, cover, info, defaults, null);
        history.admin(row.getRoomNo(), adminId, RoomOperationType.CREATE, creationData(row));
        return RoomViews.of(row, cover == null ? null : defaults.getDefaultRoomCoverKey());
    }

    /** 创建记录只保留名称及房主，避免写入审核凭证。 */
    private static java.util.Map<String, String> creationData(RoomInfoDO row) {
        return java.util.Map.of(RoomInfoField.ROOM_NAME.getField(), row.getRoomName(), "ownerUserId", row.getOwnerUserId());
    }

    /** 已解散的记录仍占用首次建房资格，不向客户端展示旧房间资料。 */
    @Override
    public RoomOwnership mine(String ownerUserId) {
        RoomInfoDO row = rooms.getByOwner(ownerUserId);
        if (row == null) {
            return new RoomOwnership(false, null);
        }
        RoomView room = RoomStatus.ACTIVE.matches(row.getStatus()) ? detailView(row, ownerUserId) : null;
        return new RoomOwnership(true, room);
    }

    /** 个人主页只查询目标房间号，密码和黑名单由实际进房时校验。 */
    @Override
    public String track(String viewer, String userId) {
        var target = accounts.getByUserId(userId);
        // 与个人主页的可见性保持一致，不公开已注销账号的在房信息。
        if (target == null || AccountStatus.CANCELLED.matches(target.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        if (blacklist.restricted(viewer, userId)) {
            return null;
        }
        String roomNo = snapshots.currentRoomNo(userId);
        // 解散事务可能已提交而 Redis 还在清理，返回前复核房间状态。
        if (roomNo == null || !rooms.active(roomNo)) {
            roomNo = rooms.getActiveRoomNoByOwner(userId);
        }
        // 已选中的房间不可访问时不能改跳目标用户的其他房间。
        return roomNo == null || admission.blocked(roomNo, viewer) ? null : roomNo;
    }

    @Override
    public RoomView detail(String roomNo, String viewerId) {
        RoomInfoDO row = rooms.getByRoomNo(roomNo);
        // 已解散的房间仍保留数据库记录，房外查询统一按不存在处理。
        if (row == null || !RoomStatus.ACTIVE.matches(row.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        if (admission.blocked(roomNo, viewerId)) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        RoomView view = detailView(row, viewerId);
        if (view == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        return view;
    }

    /** 两个详情入口共用封面可见性和房主申请信息，查询期间已解散时返回空。 */
    private RoomView detailView(RoomInfoDO row, String viewerId) {
        RoomView view = RoomViews.forApp(resources, settings, List.of(row), viewerId).getFirst();
        // 只有房主能查看最新解散申请。
        if (!row.getOwnerUserId().equals(viewerId)) {
            return view;
        }
        var latest = dissolveRequests.latest(view.getRoomNo());
        if (latest == null) {
            return view;
        }
        view.setDissolveReviewStatus(latest.getReviewStatus());
        return switch (latest.getReviewStatus()) {
            case PENDING -> {
                view.setDissolveExpireTime(latest.getExpireTime());
                yield view;
            }
            case REJECTED -> view;
            // 读取房间与读取申请之间可能已正式解散。
            case APPROVED, AUTO_APPROVED, ADMIN_DISSOLVED, OWNER_CANCELLED -> null;
        };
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
        List<RoomInfoDO> rows = rooms.listBeforeId(condition.getViewerUserId(), countryCode, CursorPages.id(cursor), CursorPages.fetchSize(pageSize));
        List<RoomInfoDO> page = CursorPages.pageRows(rows, pageSize);
        List<RoomView> items = cards.list(page, condition.getViewerUserId());
        return CursorPages.page(rows.size(), pageSize, page, RoomInfoDO::getCreated, RoomInfoDO::getId, items);
    }

    @Override
    public PageResult<RoomView> online(RoomListQuery query) {
        return onlineRooms.list(query);
    }

    /**
     * 后台分页包含已解散房间，封面按公开规则展示。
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
        // 普通管理列表只看公开封面，原始图片保留在专用审核入口。
        List<RoomView> items = RoomViews.forApp(resources, settings, records);
        return new OffsetPage<>(items, result.getTotal(), pageNo, pageSize);
    }

    /** 后台直接解散不要求房主先发起申请。 */
    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void dissolveByRoomNo(String roomNo, long adminId) {
        RoomInfoDO row = rooms.lock(roomNo);
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        if (!RoomStatus.ACTIVE.matches(row.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "房间已解散");
        }
        // 和房主申请、运营审核共用房间锁，保证解散后不遗留待审申请。
        Long id = dissolveRequests.pendingId(roomNo);
        if (id != null && dissolveRequests.adminDissolve(id, adminId,
                RoomDissolveReviewStatus.ADMIN_DISSOLVED.getSystemRemark()) != 1) {
            throw new BizException(ErrorCode.CONFLICT, "申请已处理，请刷新后重试");
        }
        lifecycle.close(roomNo);
        history.admin(roomNo, adminId, RoomOperationType.DISSOLVE, id == null ? null : java.util.Map.of("requestId", id));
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
            RoomInfoSupport info, RoomSetting defaults, String submitter) {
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
            covers.submit(submitter, null, cover);
        }
        return row;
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
