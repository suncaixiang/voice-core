package com.voice.room.service.impl;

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
import com.voice.room.dao.RoomBackgroundMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomBackgroundDO;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomAccessType;
import com.voice.room.enums.RoomStatus;
import com.voice.room.model.RoomAdminQuery;
import com.voice.room.model.RoomBackgroundQuery;
import com.voice.room.model.RoomListQuery;
import com.voice.room.model.RoomView;
import com.voice.room.model.command.CreateRoomCommand;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.model.command.RoomBackgroundCommand;
import com.voice.room.service.RoomMemberService;
import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.enums.RoomRole;
import com.voice.room.service.RoomService;
import com.voice.room.util.OrdinaryRoomNos;
import com.voice.room.util.RoomFilters;
import com.voice.room.util.RoomNames;
import com.voice.room.util.RoomViews;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.MediaReviewService;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 创建和解散房间、客户端列表、后台分页，以及背景图库。
 *
 * @author scx
 */
@Service
public class RoomServiceImpl implements RoomService {
    /** 分配房间号的重试次数。 */
    private static final int ROOM_NO_ATTEMPTS = 20;

    /** 解散时清理在线会话和管理员关系。 */
    @Resource
    private RoomMemberService members;
    /** 房间管理操作在写入前复核会话和角色。 */
    @Resource
    private RoomAccessPolicy access;
    /** 客户端列表共用的封面和在线成员展示。 */
    @Resource
    private RoomCardSupport cards;
    /** 随机在线房间独立分页，不改变普通列表的顺序及空房展示。 */
    @Resource
    private OnlineRoomListSupport onlineRooms;
    /** 复用管理员变更的房间行锁，串行处理解散和授权。 */
    @Resource
    private RoomAdminMapper roomLocks;
    /** 房间资料。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 背景图库。 */
    @Resource
    private RoomBackgroundMapper backgrounds;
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

    /**
     * 写入房间。客户端一人一间且解散后不能再建；后台只拦未解散的。
     */
    @Override
    public RoomView create(CreateRoomCommand command) {
        // 没有创建参数时，房主和封面都取不到。
        if (command == null) {
            throw new BizException(ErrorCode.BAD_REQUEST);
        }
        RoomOwnerSupport owners = owners();
        UserAccountDO owner = owners.requireOwner(command.getOwnerUserId());
        owners.rejectIfOwnerBlocked(owner.getUserId(), command.isAdminCreate());
        MediaResourceDO cover = owners.bindCover(command.getCoverKey(), command.isAdminCreate());
        // App 创建和后台代建共用一次配置读取，已存在的房间不随默认值变化。
        RoomSetting defaults = settings.cached();
        RoomInfoDO row = newRoom(owner, command, cover, owners, defaults);
        insertRoom(row);
        // 代建没传封面时没有审核单，不能拿空单去跑机器初审。
        if (cover != null) {
            reviews.runMachine(List.of(reviews.open(cover)));
        }
        // 本次提交的封面尚未审核，事务提交后机审才会启动。
        return RoomViews.of(row, cover == null ? null : defaults.getDefaultRoomCoverKey());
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
        if (members.requireSession(operator).roomRole() != RoomRole.OWNER) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
        dissolveActive(row);
    }

    /**
     * 后台解散一间仍有效的房间。
     */
    @Override
    public void dissolveByRoomNo(String roomNo) {
        RoomInfoDO row = rooms.getByRoomNo(roomNo);
        // 房间号不存在时不能把解散写成成功。
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        dissolveActive(row);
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
        rooms.updateCountryByOwner(ownerUserId, countryCode, AppClock.now());
    }

    /** 房主或管理员更换当前房间的背景，图库记录保持不变。 */
    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void setBackground(RoomSessionCommand operator, String backgroundKey) {
        RoomInfoDO room = access.lockManagedRoom(operator);
        String key = catalog().requireEnabledKey(backgroundKey);
        // 同一张图重复提交仍成功，保留上一次实际修改的时间。
        if (key.equals(room.getBackgroundKey())) {
            return;
        }
        if (rooms.setBackground(room.getRoomNo(), key, AppClock.now()) == 0) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
    }

    /**
     * 启用中的背景图。
     */
    @Override
    public List<RoomBackgroundDO> listEnabledBackgrounds() {
        return catalog().listEnabled();
    }

    /**
     * 背景图库分页。含停用。
     */
    @Override
    public OffsetPage<RoomBackgroundDO> pageBackgrounds(RoomBackgroundQuery query) {
        return catalog().page(query);
    }

    /**
     * 新增一条背景。对象键须已上传。
     */
    @Override
    public long createBackground(RoomBackgroundCommand command) {
        return catalog().create(command);
    }

    /**
     * 修改一条背景。新对象键才再核运营图。
     */
    @Override
    public void updateBackground(long id, RoomBackgroundCommand command) {
        catalog().update(id, command);
    }

    /**
     * 填好一间新房的资料。状态为 ACTIVE。
     */
    private RoomInfoDO newRoom(UserAccountDO owner, CreateRoomCommand command, MediaResourceDO cover,
            RoomOwnerSupport owners, RoomSetting defaults) {
        RoomInfoDO row = new RoomInfoDO();
        row.setRoomNo(allocateRoomNo());
        row.setOwnerUserId(owner.getUserId());
        row.setRoomName(sensitiveWords.mask(RoomNames.require(command.getRoomName())));
        row.setCoverKey(cover == null ? null : cover.getObjectKey());
        // 建房允许不选背景，客户端此时使用默认图。
        if (StringUtils.hasText(command.getBackgroundKey())) {
            row.setBackgroundKey(catalog().requireEnabledKey(command.getBackgroundKey()));
        }
        row.setIntroduction(owners.introduction(command.getIntroduction()));
        row.setCountryCode(RoomOwnerSupport.country(owner.getCountryCode()));
        row.setAccessType(RoomAccessType.OPEN.name());
        row.setSeatCount(defaults.getDefaultSeatCount());
        row.setSeatMode(defaults.getDefaultSeatMode());
        row.setQueueMode(defaults.getDefaultQueueMode());
        row.setStatus(RoomStatus.ACTIVE.name());
        LocalDateTime now = AppClock.now();
        row.setCreated(now);
        row.setModified(now);
        return row;
    }

    /**
     * 确认是房主自己的房间。
     */
    private RoomInfoDO requireOwnedRoom(String roomNo, String ownerUserId) {
        RoomFilters.requireText(roomNo);
        RoomFilters.requireText(ownerUserId);
        RoomInfoDO row = roomLocks.lock(roomNo.strip());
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
        members.close(row.getRoomNo());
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

    /**
     * 创建时的房主和图片校验。
     */
    private RoomOwnerSupport owners() {
        return new RoomOwnerSupport(accounts, rooms, resources, sensitiveWords);
    }

    /**
     * 背景图库。
     */
    private RoomBackgroundSupport catalog() {
        return new RoomBackgroundSupport(backgrounds, resources);
    }

}
