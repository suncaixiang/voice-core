package com.voice.room.service.impl;

import com.voice.room.service.RoomLifecycleService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.common.api.PageResult;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.CursorCodec;
import com.voice.config.model.CountryItem;
import com.voice.config.service.CountryService;
import com.voice.config.service.SensitiveWordService;
import com.voice.room.service.RoomSettingService;
import com.voice.room.model.RoomSetting;
import com.voice.infrastructure.media.ImageScene;
import com.voice.room.dao.RoomBackgroundMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomSessionView;
import com.voice.room.dao.RoomDissolveRequestMapper;
import com.voice.room.dataobject.RoomDissolveRequestDO;
import com.voice.room.enums.RoomDissolveReviewStatus;
import com.voice.room.dataobject.RoomBackgroundDO;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomStatus;
import com.voice.room.model.RoomListQuery;
import com.voice.room.model.RoomView;
import com.voice.room.util.RoomViews;
import com.voice.room.model.command.CreateRoomCommand;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.model.command.RoomBackgroundCommand;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.model.RoomCoverImage;
import com.voice.user.dao.MediaChangeRequestMapper;
import com.voice.user.dataobject.MediaChangeRequestDO;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.MediaReviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 必填封面、一人一间、解散后再创建、后台代建、非法背景键，以及列表不含已解散。
 *
 * @author scx
 */
class RoomServiceImplTest {
    /** 合法的房间封面对象键。 */
    private static final String COVER_KEY = "room-cover/20261214/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.jpg";
    /** 启用中的背景对象键。 */
    private static final String BACKGROUND_KEY = "admin/20261215/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb.jpg";

    /** 正式解散及提交后清理。 */
    private final RoomLifecycleService lifecycle = mock(RoomLifecycleService.class);
    private RoomBackgroundServiceImpl gallery;
    private final RoomAdminMapper roomLocks = mock(RoomAdminMapper.class);
    /** 最新解散申请及待审记录。 */
    private final RoomDissolveRequestMapper requests = mock(RoomDissolveRequestMapper.class);
    /** 房主提交解散申请。 */
    private final RoomDissolveServiceImpl dissolutions = new RoomDissolveServiceImpl();
    private final RoomInfoMapper rooms = mock(RoomInfoMapper.class);
    private final RoomBackgroundMapper backgrounds = mock(RoomBackgroundMapper.class);
    /** 登录对应的房间会话。 */
    private final RoomSessionStore sessionStore = mock(RoomSessionStore.class);
    /** 在线状态和头像快照。 */
    private final RoomSnapshots snapshots = mock(RoomSnapshots.class);
    /** 在线房间索引。 */
    private final RoomOnlineIndex onlineIndex = mock(RoomOnlineIndex.class);
    private final UserAccountMapper accounts = mock(UserAccountMapper.class);
    /** 模拟后台默认封面。 */
    private final RoomSettingService settings = mock(RoomSettingService.class);
    /** 每个测试使用独立的房间设置。 */
    private final RoomSetting defaults = new RoomSetting();
    /** 本页可展示的国家及国旗。 */
    private final CountryService countries = mock(CountryService.class);
    private final MediaResourceService resources = mock(MediaResourceService.class);
    /** 校验创建入口绑定实际封面提交人。 */
    private final MediaChangeRequestMapper changes = mock(MediaChangeRequestMapper.class);
    private final MediaReviewService reviews = mock(MediaReviewService.class);
    private final SensitiveWordService sensitiveWords = mock(SensitiveWordService.class);
    private final RoomServiceImpl service = new RoomServiceImpl();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(service, "admission", org.mockito.Mockito.mock(RoomBlacklistStore.class));
        ReflectionTestUtils.setField(service, "blacklist", org.mockito.Mockito.mock(com.voice.user.service.UserBlacklistService.class));
        ReflectionTestUtils.setField(service, "dissolveRequests", requests);
        ReflectionTestUtils.setField(service, "lifecycle", lifecycle);
        // 通过真实房间行锁入口和角色判断，模拟底层存储返回的会话与授权。
        var snapshot = new RoomMemberSnapshot();
        ReflectionTestUtils.setField(snapshot, "rooms", rooms);
        var access = new RoomAccessPolicy();
        ReflectionTestUtils.setField(access, "snapshot", snapshot);
        ReflectionTestUtils.setField(access, "sessionStore", sessionStore);
        ReflectionTestUtils.setField(access, "snapshots", snapshots);
        ReflectionTestUtils.setField(access, "relations", roomLocks);
        ReflectionTestUtils.setField(dissolutions, "snapshot", snapshot);
        ReflectionTestUtils.setField(dissolutions, "access", access);
        ReflectionTestUtils.setField(dissolutions, "requests", requests);
        ReflectionTestUtils.setField(dissolutions, "lifecycle", lifecycle);
        gallery = new RoomBackgroundServiceImpl(backgrounds, resources);
        ReflectionTestUtils.setField(gallery, "publisher", mock(RoomEventPublisher.class));
        ReflectionTestUtils.setField(gallery, "history", mock(RoomOperationLogService.class));
        ReflectionTestUtils.setField(service, "publisher", mock(RoomEventPublisher.class));
        ReflectionTestUtils.setField(service, "history", mock(RoomOperationLogService.class));
        ReflectionTestUtils.setField(gallery, "rooms", rooms);
        ReflectionTestUtils.setField(gallery, "access", access);
        ReflectionTestUtils.setField(service, "rooms", rooms);
        defaults.setDefaultSeatCount(12);
        defaults.setDefaultSeatMode("FREE");
        defaults.setDefaultQueueMode("AUTO");
        when(settings.cached()).thenReturn(defaults);
        var images = new com.voice.user.service.impl.ProfileImageDisplayServiceImpl();
        ReflectionTestUtils.setField(images, "accounts", accounts);
        var userSettings = mock(com.voice.config.service.UserSettingService.class);
        when(userSettings.defaultImage(ImageScene.AVATAR, "FEMALE")).thenReturn("admin/default.png");
        ReflectionTestUtils.setField(images, "settings", userSettings);
        var cards = new RoomCardSupport(resources, settings, snapshots, images, countries);
        ReflectionTestUtils.setField(cards, "blacklist", mock(com.voice.user.service.UserBlacklistService.class));
        ReflectionTestUtils.setField(service, "cards", cards);
        ReflectionTestUtils.setField(service, "onlineRooms", new OnlineRoomListSupport(onlineIndex, rooms, cards));
        ReflectionTestUtils.setField(service, "backgrounds", gallery);
        ReflectionTestUtils.setField(service, "accounts", accounts);
        ReflectionTestUtils.setField(service, "snapshots", snapshots);
        ReflectionTestUtils.setField(service, "resources", resources);
        ReflectionTestUtils.setField(service, "settings", settings);
        ReflectionTestUtils.setField(service, "covers", new RoomCoverWriter(changes, resources, reviews));
        ReflectionTestUtils.setField(service, "sensitiveWords", sensitiveWords);
        when(sensitiveWords.masker()).thenReturn(java.util.function.UnaryOperator.identity());
        when(rooms.countByRoomNo(anyString())).thenReturn(0);
        when(rooms.countByOwner(anyString())).thenReturn(0);
        when(rooms.countActiveByOwner(anyString())).thenReturn(0);
        when(rooms.insert(any(RoomInfoDO.class))).thenAnswer(invocation -> {
            RoomInfoDO row = invocation.getArgument(0);
            row.setId(11L);
            return 1;
        });
        when(accounts.lockRoomOwner("37261948")).thenReturn(owner(AccountType.REGULAR, AccountStatus.NORMAL));
        when(resources.find(ImageScene.ROOM_COVER, COVER_KEY)).thenReturn(cover(MediaResourceStatus.UPLOADED));
        when(reviews.open(any())).thenReturn(9L);
        when(backgrounds.getEnabledByObjectKey(BACKGROUND_KEY)).thenReturn(catalog());
    }

    /** 受限关系不能查询位置。目标在无权访问的房间时也不能跳转到其名下房。 */
    @Test
    void trackHidesBlockedTargetAndRestrictedDestination() {
        var blocks = mock(com.voice.user.service.UserBlacklistService.class);
        var admission = mock(RoomBlacklistStore.class);
        ReflectionTestUtils.setField(service, "blacklist", blocks);
        ReflectionTestUtils.setField(service, "admission", admission);
        when(accounts.getByUserId("37261948")).thenReturn(owner(AccountType.REGULAR, AccountStatus.NORMAL));
        when(blocks.restricted("87654321", "37261948")).thenReturn(true, false);
        assertNull(service.track("87654321", "37261948"));
        verify(snapshots, never()).currentRoomNo(anyString());
        when(snapshots.currentRoomNo("37261948")).thenReturn("0123456");
        when(rooms.active("0123456")).thenReturn(true);
        when(admission.blocked("0123456", "87654321")).thenReturn(true);
        assertNull(service.track("87654321", "37261948"));
        verify(rooms, never()).getActiveRoomNoByOwner(anyString());
    }

    /** 对方已确认进房时直接返回所在房间，游客同样可以作为查询目标。 */
    @Test
    void trackPrefersConfirmedRoom() {
        when(accounts.getByUserId("37261948")).thenReturn(owner(AccountType.GUEST, AccountStatus.NORMAL));
        when(snapshots.currentRoomNo("37261948")).thenReturn("0123456");
        when(rooms.active("0123456")).thenReturn(true);

        assertEquals("0123456", service.track("87654321", "37261948"));
        verify(rooms, never()).getActiveRoomNoByOwner(anyString());
    }

    /** 不在房或原房间已解散时回退到名下有效房间，没有则不跳转。 */
    @Test
    void trackFallsBackToActiveOwnedRoom() {
        when(accounts.getByUserId("37261948")).thenReturn(owner(AccountType.REGULAR, AccountStatus.NORMAL));
        when(snapshots.currentRoomNo("37261948")).thenReturn(null, "7654321", null);
        when(rooms.getActiveRoomNoByOwner("37261948")).thenReturn("0123456", "0123456", null);

        assertEquals("0123456", service.track("87654321", "37261948"));
        assertEquals("0123456", service.track("87654321", "37261948"));
        verify(rooms).active("7654321");
        assertNull(service.track("87654321", "37261948"));
    }

    /** 已注销或不存在的账号不能查询在房信息。 */
    @Test
    void trackRejectsMissingOrCancelledTarget() {
        when(accounts.getByUserId("37261948")).thenReturn(null, owner(AccountType.REGULAR, AccountStatus.CANCELLED));

        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class, () -> service.track("87654321", "37261948")).errorCode());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class, () -> service.track("87654321", "37261948")).errorCode());
        verify(snapshots, never()).currentRoomNo(anyString());
        verify(rooms, never()).getActiveRoomNoByOwner(anyString());
    }

    /** 读取失败时不能把查询人误导到房主自己的房间。 */
    @Test
    void trackDoesNotFallBackOnRedisFailure() {
        when(accounts.getByUserId("37261948")).thenReturn(owner(AccountType.REGULAR, AccountStatus.NORMAL));
        when(snapshots.currentRoomNo("37261948")).thenThrow(new BizException(ErrorCode.ROOM_UNAVAILABLE));

        assertEquals(ErrorCode.ROOM_UNAVAILABLE,
                assertThrows(BizException.class, () -> service.track("87654321", "37261948")).errorCode());
        verify(rooms, never()).getActiveRoomNoByOwner(anyString());
    }

    /** 过期和解散的房间不占展示位置。翻页使用最后扫描的位置，与本页展示顺序无关。 */
    @Test
    void onlineSkipsStaleRoomsAndContinuesAfterTheLastDisplayedCandidate() {
        var query = new RoomListQuery();
        query.setSize(2);
        var first = room(11L, null);
        var second = room(12L, null);
        second.setRoomNo("8123456");
        var third = room(13L, null);
        third.setRoomNo("8234567");
        // 起点心跳已经过期，第二间在数据库已解散，第三间只有一位未设置头像的成员。
        when(onlineIndex.onlineRooms("", "", 3)).thenReturn(List.of(new RoomOnlinePreview("0123456", 0, List.of()),
                new RoomOnlinePreview("0321456", 1, List.of()), new RoomOnlinePreview("4829173", 1, List.of())));
        when(rooms.listActiveByRoomNos(null, List.of("0321456", "4829173"))).thenReturn(List.of(first));
        var extra = new RoomOnlinePreview("8234567", 1, List.of("53100000"));
        when(onlineIndex.onlineRooms("0123456", "4829173", 3)).thenReturn(List.of(
                new RoomOnlinePreview("8123456", 2, List.of()), extra));
        when(rooms.listActiveByRoomNos(null, List.of("8123456", "8234567"))).thenReturn(List.of(third, second));

        var page = service.online(query);
        assertEquals(Set.of("4829173", "8123456"), Set.copyOf(page.items().stream().map(RoomView::getRoomNo).toList()));
        assertEquals(3, page.items().stream().mapToLong(RoomView::getOnlineCount).sum());
        verify(accounts, never()).listPublicAvatars(any());
        query.setCursor(page.nextCursor());
        when(onlineIndex.onlineRooms("0123456", "8123456", 3)).thenReturn(List.of(extra));
        when(rooms.listActiveByRoomNos(null, List.of("8234567"))).thenReturn(List.of(third));
        var last = service.online(query);
        assertEquals(List.of("8234567"), last.items().stream().map(RoomView::getRoomNo).toList());
        assertNull(last.nextCursor());
        verify(snapshots, never()).previews(any());
    }

    /** 大量心跳同时过期时限制单次扫描，后续请求仍能读到未检查的房间。 */
    @Test
    void onlineContinuesPastExpiredBatches() {
        var query = new RoomListQuery();
        query.setSize(1);
        for (int batch = 0; batch < 5; batch++) {
            int offset = 1000000 + batch * 2;
            String after = batch == 0 ? "" : String.valueOf(offset - 1);
            when(onlineIndex.onlineRooms(batch == 0 ? "" : "1000000", after, 2)).thenReturn(List.of(
                    new RoomOnlinePreview(String.valueOf(offset), 0, List.of()),
                    new RoomOnlinePreview(String.valueOf(offset + 1), 0, List.of())));
        }
        var empty = service.online(query);
        assertEquals(List.of(), empty.items());
        verify(rooms, never()).listActiveByRoomNos(any(), any());
        query.setCursor(empty.nextCursor());
        when(onlineIndex.onlineRooms("1000000", "1000009", 2)).thenReturn(List.of(
                new RoomOnlinePreview("4829173", 1, List.of())));
        when(rooms.listActiveByRoomNos(null, List.of("4829173"))).thenReturn(List.of(room(11L, null)));
        var last = service.online(query);
        assertEquals("4829173", last.items().getFirst().getRoomNo());
        assertNull(last.nextCursor());
    }

    /** 无人在线时不查空集合，普通列表的时间游标不能混用。 */
    @Test
    void onlineStopsWhenEmptyAndRejectsTimeCursor() {
        var query = new RoomListQuery();
        var empty = service.online(query);
        assertEquals(List.of(), empty.items());
        assertNull(empty.nextCursor());
        verify(onlineIndex).onlineRooms("", "", 21);
        verify(rooms, never()).listActiveByRoomNos(any(), any());
        query.setCursor(CursorCodec.encode(LocalDateTime.of(2026, 12, 17, 10, 0), 1));
        assertEquals(ErrorCode.BAD_REQUEST, assertThrows(BizException.class, () -> service.online(query)).errorCode());
    }

    /** 复制房间资料后仍以审核结果为准，防止原图透出。 */
    @Test
    void roomViewUsesReviewedCoverOnly() {
        RoomInfoDO row = room(11L, COVER_KEY);
        row.setBackgroundKey(BACKGROUND_KEY);
        RoomView hidden = RoomViews.of(row, null);
        assertNull(hidden.getCoverKey());
        assertEquals(BACKGROUND_KEY, hidden.getBackgroundKey());
        assertEquals("4829173", hidden.getRoomNo());
        assertEquals("37261948", hidden.getOwnerUserId());
        assertEquals(COVER_KEY, RoomViews.of(row, COVER_KEY).getCoverKey());
    }

    @Test
    void createWritesOpenRoomAndCopiesCountry() {
        RoomView view = service.create(command(COVER_KEY));
        assertEquals("Night Talk", view.getRoomName());
        assertEquals("37261948", view.getOwnerUserId());
        assertEquals("SA", view.getCountryCode());
        assertEquals("OPEN", view.getAccessType());
        assertEquals(RoomStatus.ACTIVE.name(), view.getStatus());
        assertEquals(12, view.getSeatCount());
        assertEquals(7, view.getRoomNo().length());
        assertNull(view.getCoverKey());
        assertNull(view.getBackgroundKey());
        verify(changes).insert(org.mockito.ArgumentMatchers.argThat((MediaChangeRequestDO row) ->
                "37261948".equals(row.getUserId()) && row.getPreviousKey() == null && row.getReviewId() == 9L));
        verify(reviews).open(any());
        verify(reviews).runMachine(List.of(9L));
    }

    /** 运营修改后的上麦方式、排麦批准方式和麦位数同时写入两种建房入口。 */
    @Test
    void appliesRoomDefaultsToAppAndAdminCreation() {
        defaults.setDefaultSeatCount(24);
        defaults.setDefaultSeatMode("QUEUE");
        defaults.setDefaultQueueMode("MANUAL");
        defaults.setDefaultRoomCoverKey("admin/default.png");
        for (RoomView result : List.of(service.create(command(COVER_KEY)), service.createByAdmin(command(COVER_KEY), 9L))) {
            assertEquals(24, result.getSeatCount());
            assertEquals("QUEUE", result.getSeatMode());
            assertEquals("MANUAL", result.getQueueMode());
            assertEquals("admin/default.png", result.getCoverKey());
        }
        // 运营代建不能把预览权限给房主，也不能将后台账号写成 App 用户号。
        verify(changes).insert(org.mockito.ArgumentMatchers.argThat((MediaChangeRequestDO row) ->
                row.getUserId() == null && COVER_KEY.equals(row.getObjectKey())));
    }

    /** 两个入口必须先串行锁定房主，再按各自规则检查房间数量。 */
    @Test
    void ownerLockPrecedesEligibilityCheck() {
        var app = command(COVER_KEY);
        var admin = command(null);
        service.create(app);
        service.createByAdmin(admin, 9L);
        var calls = org.mockito.Mockito.inOrder(accounts, rooms);
        calls.verify(accounts).lockRoomOwner("37261948");
        calls.verify(rooms).countByOwner("37261948");
        calls.verify(accounts).lockRoomOwner("37261948");
        calls.verify(rooms).countActiveByOwner("37261948");
    }

    @Test
    void createRequiresCover() {
        BizException ex = assertThrows(BizException.class, () -> service.create(command(null)));
        assertEquals(ErrorCode.BAD_REQUEST, ex.errorCode());
        verify(rooms, never()).insert(any(RoomInfoDO.class));
    }

    @Test
    void createRejectsSecondRoom() {
        when(rooms.countByOwner("37261948")).thenReturn(1);
        BizException ex = assertThrows(BizException.class, () -> service.create(command(COVER_KEY)));
        assertEquals(ErrorCode.ROOM_EXISTS, ex.errorCode());
        verify(rooms, never()).insert(any(RoomInfoDO.class));
    }

    @Test
    void createRejectsAfterDissolve() {
        when(rooms.countByOwner("37261948")).thenReturn(1);
        when(rooms.countActiveByOwner("37261948")).thenReturn(0);
        BizException ex = assertThrows(BizException.class, () -> service.create(command(COVER_KEY)));
        assertEquals(ErrorCode.ROOM_EXISTS, ex.errorCode());
    }

    @Test
    void adminCreateAllowedWhenOnlyDissolved() {
        when(rooms.countByOwner("37261948")).thenReturn(1);
        when(rooms.countActiveByOwner("37261948")).thenReturn(0);
        CreateRoomCommand command = command(null);
        RoomView view = service.createByAdmin(command, 9L);
        assertEquals(RoomStatus.ACTIVE.name(), view.getStatus());
        assertNull(view.getCoverKey());
        verify(rooms).insert(any(RoomInfoDO.class));
        verify(reviews, never()).open(any());
    }

    @Test
    void adminCreateRejectsWhenActiveExists() {
        when(rooms.countActiveByOwner("37261948")).thenReturn(1);
        CreateRoomCommand command = command(COVER_KEY);
        BizException ex = assertThrows(BizException.class, () -> service.createByAdmin(command, 9L));
        assertEquals(ErrorCode.ROOM_EXISTS, ex.errorCode());
        verify(rooms, never()).insert(any(RoomInfoDO.class));
    }

    @Test
    void createBindsEnabledBackground() {
        CreateRoomCommand command = command(COVER_KEY);
        command.setBackgroundKey(BACKGROUND_KEY);
        RoomView view = service.create(command);
        assertEquals(BACKGROUND_KEY, view.getBackgroundKey());
    }

    @Test
    void createRejectsInvalidBackground() {
        CreateRoomCommand command = command(COVER_KEY);
        command.setBackgroundKey("admin/20261215/cccccccccccccccccccccccccccccccc.jpg");
        BizException ex = assertThrows(BizException.class, () -> service.create(command));
        assertEquals(ErrorCode.BAD_REQUEST, ex.errorCode());
        verify(rooms, never()).insert(any(RoomInfoDO.class));
    }

    /** 房主与已授权管理员都能换图，写入图库原键，重复提交不修改时间。 */
    @Test
    void managersSetEnabledBackground() {
        var row = room(11L, COVER_KEY);
        when(rooms.lock("4829173")).thenReturn(row);
        var owner = operator("37261948");
        var admin = operator("37261949");
        when(roomLocks.isAdmin("4829173", admin.userId())).thenReturn(true);
        when(sessionStore.verify("4829173", owner)).thenReturn(session(RoomRole.OWNER));
        when(sessionStore.verify("4829173", admin)).thenReturn(session(RoomRole.ADMIN));
        when(rooms.setBackground(eq("4829173"), eq(BACKGROUND_KEY), any())).thenReturn(1);

        gallery.setBackground(owner, " " + BACKGROUND_KEY + " ");
        verify(rooms).setBackground(eq("4829173"), eq(BACKGROUND_KEY), any());
        gallery.setBackground(admin, BACKGROUND_KEY);
        row.setBackgroundKey(BACKGROUND_KEY);
        gallery.setBackground(admin, BACKGROUND_KEY);
        verify(rooms, org.mockito.Mockito.times(2)).setBackground(eq("4829173"), eq(BACKGROUND_KEY), any());
        verify(backgrounds, never()).update(any());
    }

    /** 离房、已撤权或房间解散时不能继续使用原会话换图。 */
    @Test
    void rejectsBackgroundChangeAfterAccessIsLost() {
        var row = room(11L, COVER_KEY);
        when(rooms.lock("4829173")).thenReturn(row);
        var user = operator("37261949");
        // 数据库没有授权时，会话仍显示管理员和已降为普通成员都要拒绝。
        for (RoomRole role : List.of(RoomRole.ADMIN, RoomRole.MEMBER)) {
            when(sessionStore.verify("4829173", user)).thenReturn(session(role));
            assertEquals(ErrorCode.ROOM_PERMISSION_DENIED, assertThrows(BizException.class,
                    () -> gallery.setBackground(user, BACKGROUND_KEY)).errorCode());
        }
        when(sessionStore.verify("4829173", user)).thenThrow(new BizException(ErrorCode.ROOM_SESSION_EXPIRED));
        assertEquals(ErrorCode.ROOM_SESSION_EXPIRED, assertThrows(BizException.class,
                () -> gallery.setBackground(user, BACKGROUND_KEY)).errorCode());
        row.setStatus(RoomStatus.DISSOLVED.name());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class,
                () -> gallery.setBackground(user, BACKGROUND_KEY)).errorCode());
        verify(rooms, never()).setBackground(any(), any(), any());
    }

    /** 未启用的背景和用户上传的图片均不能写入房间。 */
    @Test
    void rejectsBackgroundOutsideEnabledGallery() {
        var owner = operator("37261948");
        when(rooms.lock("4829173")).thenReturn(room(11L, COVER_KEY));
        when(sessionStore.verify("4829173", owner)).thenReturn(session(RoomRole.OWNER));
        for (String key : List.of("admin/disabled.jpg", COVER_KEY)) {
            assertEquals(ErrorCode.BAD_REQUEST, assertThrows(BizException.class,
                    () -> gallery.setBackground(owner, key)).errorCode());
        }
        verify(rooms, never()).setBackground(any(), any(), any());
    }

    /** 当前房间已确认的在线角色。 */
    private static RoomSessionView session(RoomRole role) {
        return new RoomSessionView("4829173", "sid", role, true, 1, 1, 1, null, null, null, null);
    }

    @Test
    void createOpensCoverReviewAndHidesUnpassedCover() {
        defaults.setDefaultRoomCoverKey("admin/default.png");
        RoomView view = service.create(command(COVER_KEY));
        assertEquals("admin/default.png", view.getCoverKey());
        verify(reviews).open(any());
        verify(reviews).runMachine(List.of(9L));
    }

    @Test
    void createRejectsIncompleteAccount() {
        when(accounts.lockRoomOwner("37261948")).thenReturn(owner(AccountType.REGULAR, AccountStatus.INCOMPLETE));
        BizException ex = assertThrows(BizException.class, () -> service.create(command(COVER_KEY)));
        assertEquals(ErrorCode.PROFILE_INCOMPLETE, ex.errorCode());
    }

    @Test
    void createRejectsGuest() {
        when(accounts.lockRoomOwner("37261948")).thenReturn(owner(AccountType.GUEST, AccountStatus.NORMAL));
        BizException ex = assertThrows(BizException.class, () -> service.create(command(COVER_KEY)));
        assertEquals(ErrorCode.GUEST_RESTRICTED, ex.errorCode());
        // 运营代建时房主是目标用户，沿用原有错误。
        assertEquals(ErrorCode.PROFILE_INCOMPLETE, assertThrows(BizException.class,
                () -> service.createByAdmin(command(COVER_KEY), 9L)).errorCode());
    }

    @Test
    void createRejectsInvalidCover() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create(command("avatar/20261214/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.jpg")));
        assertEquals(ErrorCode.BAD_REQUEST, ex.errorCode());
    }

    /** 构造本次进房的操作人。 */
    private RoomSessionCommand operator(String userId) {
        return new RoomSessionCommand("4829173", userId, "login", "sid", "REGULAR", "NORMAL");
    }

    /** 等待行锁期间离开房间时，不能写库或清空成员。 */
    @Test
    void dissolveRejectsExpiredOwnerSession() {
        when(rooms.lock("4829173")).thenReturn(room(11L, COVER_KEY));
        RoomSessionCommand owner = operator("37261948");
        when(sessionStore.verify("4829173", owner)).thenThrow(new BizException(ErrorCode.ROOM_SESSION_EXPIRED));
        assertEquals(ErrorCode.ROOM_SESSION_EXPIRED, assertThrows(BizException.class, () -> dissolutions.apply(owner)).errorCode());
        verify(requests, never()).insert(any());
        verify(rooms, never()).dissolve(anyString(), any());
        verify(lifecycle, never()).close(anyString());
    }

    /** 没有建房记录时不能把正在访问的房间当成自己的房间。 */
    @Test
    void mineWithoutHistorySkipsMembershipAndDetail() {
        var mine = service.mine("37261948");
        assertFalse(mine.hasCreated());
        assertNull(mine.room());
        verify(snapshots, never()).currentRoomNo(any());
        verify(resources, never()).listCovers(any());
        verify(requests, never()).latest(any());
    }

    /** 房主可查看自己的待审封面和解散申请，查询期间解散则只返回建房记录。 */
    @Test
    void mineUsesOwnerDetailUntilDissolution() {
        var row = room(11L, COVER_KEY);
        String owner = row.getOwnerUserId();
        when(rooms.getByOwner(owner)).thenReturn(row);
        var cover = displayCover(MediaResourceStatus.REVIEWING);
        cover.setSubmitter(owner);
        when(resources.listCovers(List.of(COVER_KEY))).thenReturn(List.of(cover));
        var request = new RoomDissolveRequestDO();
        request.setReviewStatus(RoomDissolveReviewStatus.PENDING);
        request.setExpireTime(LocalDateTime.of(2026, 12, 21, 10, 0));
        when(requests.latest(row.getRoomNo())).thenReturn(request);

        var mine = service.mine(owner);
        assertTrue(mine.hasCreated());
        var detail = mine.room();
        assertEquals(row.getRoomNo(), detail.getRoomNo());
        assertEquals(COVER_KEY, detail.getDetailCoverKey());
        assertEquals("PENDING", detail.getCoverReviewStatus().name());
        assertEquals(RoomDissolveReviewStatus.PENDING, detail.getDissolveReviewStatus());
        assertEquals(request.getExpireTime(), detail.getDissolveExpireTime());
        detail.setRoomName("changed");
        assertEquals(row.getRoomName(), mine.room().getRoomName());
        request.setReviewStatus(RoomDissolveReviewStatus.APPROVED);
        var closed = service.mine(owner);
        assertTrue(closed.hasCreated());
        assertNull(closed.room());
        verify(snapshots, never()).currentRoomNo(any());
    }

    /** 详情只向房主返回当前申请，拒绝后不再显示到期时间。 */
    @Test
    void onlyOwnerSeesLatestRequest() {
        var row = room(11L, null);
        when(rooms.getByRoomNo("4829173")).thenReturn(row);
        assertNull(service.detail("4829173", "other").getDissolveReviewStatus());
        verify(requests, never()).latest(any());
        assertNull(service.detail("4829173", row.getOwnerUserId()).getDissolveReviewStatus());
        var request = new RoomDissolveRequestDO();
        request.setReviewStatus(RoomDissolveReviewStatus.PENDING);
        request.setExpireTime(java.time.LocalDateTime.of(2026, 12, 21, 10, 0));
        when(requests.latest("4829173")).thenReturn(request);
        var detail = service.detail("4829173", row.getOwnerUserId());
        assertEquals(RoomDissolveReviewStatus.PENDING, detail.getDissolveReviewStatus());
        assertEquals(request.getExpireTime(), detail.getDissolveExpireTime());
        request.setReviewStatus(RoomDissolveReviewStatus.REJECTED);
        detail = service.detail("4829173", row.getOwnerUserId());
        assertEquals(RoomDissolveReviewStatus.REJECTED, detail.getDissolveReviewStatus());
        assertNull(detail.getDissolveExpireTime());
        request.setReviewStatus(RoomDissolveReviewStatus.APPROVED);
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class,
                () -> service.detail("4829173", row.getOwnerUserId())).errorCode());
    }

    @Test
    void dissolveRejectsOtherOwner() {
        when(rooms.lock("4829173")).thenReturn(room(11L, COVER_KEY));
        BizException ex = assertThrows(BizException.class, () -> dissolutions.apply(operator("18392047")));
        assertEquals(ErrorCode.ROOM_PERMISSION_DENIED, ex.errorCode());
        verify(requests, never()).insert(any());
        verify(rooms, never()).dissolve(eq("4829173"), any());
    }

    @Test
    void dissolveByRoomNoRejectsAlreadyDissolved() {
        RoomInfoDO row = room(11L, COVER_KEY);
        row.setStatus(RoomStatus.DISSOLVED.name());
        when(rooms.lock("4829173")).thenReturn(row);
        BizException ex = assertThrows(BizException.class, () -> service.dissolveByRoomNo("4829173", 9L));
        assertEquals(ErrorCode.BAD_REQUEST, ex.errorCode());
    }

    @Test
    void syncOwnerCountryUpdatesRooms() {
        service.syncOwnerCountry("37261948", "AE");
        verify(rooms).updateCountryByOwner("37261948", "AE");
    }

    @Test
    void syncOwnerCountrySkipsBlank() {
        service.syncOwnerCountry("37261948", " ");
        service.syncOwnerCountry("37261948", null);
        service.syncOwnerCountry(null, "SA");
        verify(rooms, never()).updateCountryByOwner(anyString(), anyString());
    }

    /** 未上传封面的代建房间保持空，已拒绝的封面在未配置默认图时也不能暴露原图。 */
    @Test
    void handlesMissingAndRejectedCovers() {
        when(resources.listCovers(any())).thenReturn(List.of(displayCover(MediaResourceStatus.REJECTED)));
        var items = RoomViews.forApp(resources, settings, List.of(room(1L, null), room(2L, COVER_KEY), room(3L, "missing")));
        assertNull(items.getFirst().getCoverKey());
        assertNull(items.get(1).getCoverKey());
        assertNull(items.getLast().getCoverKey());
        verify(settings).cached();
    }

    /** 上一张公开图被人工撤回时不能回退到旧原图，新图被拒绝也不能恢复旧图。 */
    @Test
    void onlySubmitterPreviewsPendingCover() {
        var row = room(1L, COVER_KEY);
        defaults.setDefaultRoomCoverKey("default");
        var current = displayCover(MediaResourceStatus.REVIEWING);
        current.setSubmitter("admin");
        current.setPreviousKey("old");
        when(resources.listCovers(List.of(COVER_KEY))).thenReturn(List.of(current));
        assertEquals("old", RoomViews.forApp(resources, settings, List.of(row)).getFirst().getCoverKey());
        assertEquals(COVER_KEY, RoomViews.forApp(resources, settings, List.of(row), "admin").getFirst().getCoverKey());
        current.setPreviousKey(null);
        assertEquals("default", RoomViews.forApp(resources, settings, List.of(row)).getFirst().getCoverKey());
        current.setPreviousKey("old");
        current.setStatus(MediaResourceStatus.REJECTED);
        var denied = RoomViews.forApp(resources, settings, List.of(row), "admin").getFirst();
        assertEquals("default", denied.getCoverKey());
        assertNull(denied.getDetailCoverKey());
        assertEquals("REJECTED", denied.getCoverReviewStatus().name());
        assertEquals("default", RoomViews.forApp(resources, settings, List.of(row)).getFirst().getCoverKey());
        current.setStatus(MediaResourceStatus.PASSED);
        assertEquals(COVER_KEY, RoomViews.forApp(resources, settings, List.of(row)).getFirst().getCoverKey());
    }

    /** 详情保留前导零，待审封面仅返回默认图，不读取在线名单。 */
    @Test
    void detailUsesPublicCover() {
        defaults.setDefaultRoomCoverKey("admin/default.png");
        var row = room(1L, COVER_KEY);
        row.setRoomNo("0123456");
        when(rooms.getByRoomNo("0123456")).thenReturn(row);
        var pending = displayCover(MediaResourceStatus.REVIEWING);
        pending.setSubmitter("admin");
        when(resources.listCovers(any())).thenReturn(List.of(pending));
        var result = service.detail("0123456", "other");
        assertEquals("0123456", result.getRoomNo());
        assertEquals("admin/default.png", result.getCoverKey());
        assertNull(result.getDetailCoverKey());
        assertNull(service.detail("0123456", row.getOwnerUserId()).getDetailCoverKey());
        assertNull(result.getCoverReviewStatus());
        assertEquals("PENDING", service.detail("0123456", "admin").getCoverReviewStatus().name());
        assertEquals(COVER_KEY, service.detail("0123456", "admin").getCoverKey());
        assertEquals(COVER_KEY, service.detail("0123456", "admin").getDetailCoverKey());
        assertEquals(12, result.getSeatCount());
        verify(snapshots, never()).previews(any());
    }

    /** 已解散和不存在的房间对客户端返回相同错误。 */
    @Test
    void detailRejectsMissingOrDissolvedRooms() {
        var row = room(1L, null);
        row.setStatus(RoomStatus.DISSOLVED.name());
        when(rooms.getByRoomNo("4829173")).thenReturn(row);
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class, () -> service.detail("4829173", "other")).errorCode());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class, () -> service.detail("0123456", "other")).errorCode());
    }

    @Test
    void listHidesCoverUntilPassed() {
        defaults.setDefaultRoomCoverKey("admin/default.png");
        RoomInfoDO pending = room(1L, "pending-cover");
        RoomInfoDO passed = room(2L, COVER_KEY);
        passed.setRoomNo("0123456");
        when(snapshots.previews(List.of("4829173", "0123456"))).thenReturn(List.of(
                new RoomOnlinePreview("0123456", 0, List.of()), new RoomOnlinePreview("4829173", 0, List.of())));
        when(rooms.listBeforeId(null, null, null, 21)).thenReturn(List.of(pending, passed));
        var pendingImage = displayCover(MediaResourceStatus.REVIEWING);
        pendingImage.setObjectKey("pending-cover");
        when(resources.listCovers(any())).thenReturn(List.of(pendingImage, displayCover(MediaResourceStatus.PASSED)));
        PageResult<RoomView> page = service.list(new RoomListQuery());
        assertEquals(2, page.items().size());
        assertEquals("admin/default.png", page.items().get(0).getCoverKey());
        assertEquals(COVER_KEY, page.items().get(1).getCoverKey());
        assertEquals(0, page.items().getFirst().getOnlineCount());
        assertEquals(List.of(), page.items().getFirst().getOnlineAvatarKeys());
        verify(accounts, never()).listPublicAvatars(any());
        assertNull(page.nextCursor());
    }

    /** 同一国家连续翻页，空房依旧可见，额外读取的房间留给下一页。 */
    @Test
    void listKeepsCountryFilterAcrossPages() {
        var query = new RoomListQuery();
        query.setCountryCode(" sa ");
        query.setSize(1);
        var first = room(8L, null);
        var next = room(3L, null);
        next.setRoomNo("0123456");
        when(rooms.listBeforeId(null, "SA", null, 2)).thenReturn(List.of(first, next));
        when(rooms.listBeforeId(null, "SA", 8L, 2)).thenReturn(List.of(next));
        when(snapshots.previews(List.of(first.getRoomNo()))).thenReturn(List.of(
                new RoomOnlinePreview(first.getRoomNo(), 0, List.of())));
        when(snapshots.previews(List.of(next.getRoomNo()))).thenReturn(List.of(
                new RoomOnlinePreview(next.getRoomNo(), 2, List.of())));

        var page = service.list(query);
        assertEquals(List.of("4829173"), page.items().stream().map(RoomView::getRoomNo).toList());
        assertEquals(0, page.items().getFirst().getOnlineCount());
        assertEquals(8L, CursorCodec.decode(page.nextCursor()).id());
        query.setCursor(page.nextCursor());
        var last = service.list(query);
        assertEquals("0123456", last.items().getFirst().getRoomNo());
        assertEquals(2, last.items().getFirst().getOnlineCount());
        assertNull(last.nextCursor());
    }

    /** 切换至全部时允许清空国家，错误的代码不能被当作查询全部。 */
    @Test
    void listTreatsBlankAsAllAndRejectsMalformedCountry() {
        var query = new RoomListQuery();
        query.setCountryCode("   ");
        assertEquals(List.of(), service.list(query).items());
        verify(rooms).listBeforeId(null, null, null, 21);
        for (String code : List.of("A", "SAU", "S1", "中文")) {
            query.setCountryCode(code);
            assertEquals(ErrorCode.BAD_REQUEST, assertThrows(BizException.class, () -> service.list(query)).errorCode());
        }
        verify(snapshots, never()).previews(any());
    }

    /** 同页不同国家按房间代码匹配，国家停用或未配置图片时仍保留原卡片。 */
    @Test
    void listResolvesFlagsFromOneEnabledCountrySnapshot() {
        var first = room(3L, null);
        var disabled = room(2L, null);
        disabled.setRoomNo("0123456");
        disabled.setCountryCode("AE");
        var missing = room(1L, null);
        missing.setRoomNo("0123457");
        missing.setCountryCode("EG");
        when(rooms.listBeforeId(null, null, null, 21)).thenReturn(List.of(first, disabled, missing));
        when(snapshots.previews(any())).thenReturn(List.of(
                new RoomOnlinePreview(first.getRoomNo(), 0, List.of()),
                new RoomOnlinePreview(disabled.getRoomNo(), 0, List.of()),
                new RoomOnlinePreview(missing.getRoomNo(), 0, List.of())));
        var sa = new CountryItem();
        sa.setAlpha2("SA");
        sa.setFlagKey("admin/sa.png");
        var eg = new CountryItem();
        eg.setAlpha2("EG");
        eg.setFlagKey("  ");
        // 国家配置顺序与房间顺序不同，停用国家不在启用列表中。
        when(countries.enabled()).thenReturn(List.of(eg, sa));
        var cards = service.list(new RoomListQuery()).items();
        assertEquals(List.of("SA", "AE", "EG"), cards.stream().map(RoomView::getCountryCode).toList());
        assertEquals("admin/sa.png", cards.getFirst().getCountryFlagKey());
        assertNull(cards.get(1).getCountryFlagKey());
        assertNull(cards.getLast().getCountryFlagKey());
        verify(countries).enabled();
    }

    /** 游标多查的一行不读在线状态，空房保留，人数不能由头像数量推算。 */
    @Test
    void listBatchesOnlyVisibleRoomsAndPreservesAvatarOrder() {
        var query = new RoomListQuery();
        query.setSize(2);
        var latest = room(3L, COVER_KEY);
        latest.setRoomNo("0123456");
        var extra = room(1L, null);
        extra.setRoomNo("8765432");
        when(rooms.listBeforeId(null, null, null, 3)).thenReturn(List.of(latest, room(2L, null), extra));
        // 快照和账号行均故意倒序返回，验证两级关联不依赖返回位置。
        when(snapshots.previews(List.of("0123456", "4829173"))).thenReturn(List.of(
                new RoomOnlinePreview("4829173", 0, List.of()),
                new RoomOnlinePreview("0123456", 8, List.of("11223344", "22334455", "33445566"))));
        var legacy = avatar("33445566", "admin/previous-default.png");
        legacy.setGender("FEMALE");
        when(accounts.listPublicAvatars(any())).thenReturn(List.of(
                legacy, avatar("22334455", "  "), avatar("11223344", "avatar/a.png")));
        var result = service.list(query);
        assertEquals(List.of("0123456", "4829173"), result.items().stream().map(RoomView::getRoomNo).toList());
        assertEquals(8, result.items().getFirst().getOnlineCount());
        assertEquals(List.of("avatar/a.png", "admin/default.png"), result.items().getFirst().getOnlineAvatarKeys());
        assertEquals(0, result.items().getLast().getOnlineCount());
        assertEquals(List.of(), result.items().getLast().getOnlineAvatarKeys());
        assertEquals(2L, CursorCodec.decode(result.nextCursor()).id());
        verify(snapshots).previews(List.of("0123456", "4829173"));
        verify(accounts).listPublicAvatars(List.of("11223344", "22334455", "33445566"));
    }

    /** 图库查询返回独立的领域对象，保留展示字段和运营状态。 */
    @Test
    void mapsBackgroundCatalog() {
        var row = catalog();
        when(backgrounds.listEnabled()).thenReturn(List.of(row));
        var item = gallery.listEnabledBackgrounds().getFirst();
        assertEquals(row.getName(), item.getName());
        assertEquals(row.getObjectKey(), item.getObjectKey());
        assertEquals(row.getEnabled(), item.getEnabled());
        assertEquals(row.getId(), item.getId());
    }

    /** 仅模拟头像查询返回的两个字段。 */
    private static UserAccountDO avatar(String userId, String key) {
        var row = new UserAccountDO();
        row.setUserId(userId);
        row.setAvatarKey(key);
        return row;
    }

    @Test
    void listDoesNotRequestDissolvedRooms() {
        when(rooms.listBeforeId(null, null, null, 21)).thenReturn(List.of());
        service.list(new RoomListQuery());
        verify(rooms).listBeforeId(null, null, null, 21);
        verify(countries, never()).enabled();
        verify(snapshots, never()).previews(any());
        verify(accounts, never()).listPublicAvatars(any());
    }

    @Test
    void createBackgroundRejectsUnknownImage() {
        RoomBackgroundCommand command = new RoomBackgroundCommand();
        command.setName("Night");
        command.setObjectKey(BACKGROUND_KEY);
        command.setEnabled(1);
        command.setSort(0);
        BizException ex = assertThrows(BizException.class, () -> gallery.createBackground(command));
        assertEquals(ErrorCode.BAD_REQUEST, ex.errorCode());
        verify(backgrounds, never()).insert(any(RoomBackgroundDO.class));
    }

    @Test
    void createBackgroundWritesEnabledRow() {
        when(resources.find(ImageScene.ADMIN, BACKGROUND_KEY)).thenReturn(adminImage());
        when(backgrounds.insert(any(RoomBackgroundDO.class))).thenAnswer(invocation -> {
            RoomBackgroundDO row = invocation.getArgument(0);
            row.setId(3L);
            return 1;
        });
        RoomBackgroundCommand command = new RoomBackgroundCommand();
        command.setName("Night");
        command.setObjectKey(BACKGROUND_KEY);
        command.setEnabled(1);
        command.setSort(0);
        assertEquals(3L, gallery.createBackground(command));
        verify(backgrounds).insert(any(RoomBackgroundDO.class));
    }

    @Test
    void pageUsesMapperTotal() {
        Page<RoomInfoDO> result = new Page<>(1, 20);
        result.setRecords(List.of(room(11L, COVER_KEY)));
        result.setTotal(1);
        when(rooms.page(any(), any())).thenReturn(result);
        assertEquals(1, service.page(null).total());
        assertNull(service.page(null).items().get(0).getCoverKey());
    }

    private static CreateRoomCommand command(String coverKey) {
        CreateRoomCommand command = new CreateRoomCommand();
        command.setOwnerUserId("37261948");
        command.setRoomName("Night Talk");
        command.setCoverKey(coverKey);
        command.setIntroduction("late night");
        return command;
    }

    private static UserAccountDO owner(AccountType type, AccountStatus status) {
        UserAccountDO account = new UserAccountDO();
        account.setUserId("37261948");
        account.setAccountType(type.name());
        account.setStatus(status.name());
        account.setCountryCode("SA");
        return account;
    }

    private static MediaResourceDO cover(MediaResourceStatus status) {
        MediaResourceDO resource = new MediaResourceDO();
        resource.setId(8L);
        resource.setScene(ImageScene.ROOM_COVER.name());
        resource.setObjectKey(COVER_KEY);
        resource.setStatus(status.name());
        return resource;
    }

    /** 列表和详情使用的当前封面。 */
    private static RoomCoverImage displayCover(MediaResourceStatus status) {
        var image = new RoomCoverImage();
        image.setObjectKey(COVER_KEY);
        image.setStatus(status);
        return image;
    }

    private static MediaResourceDO adminImage() {
        MediaResourceDO resource = new MediaResourceDO();
        resource.setId(4L);
        resource.setScene(ImageScene.ADMIN.name());
        resource.setObjectKey(BACKGROUND_KEY);
        resource.setStatus(MediaResourceStatus.UPLOADED.name());
        return resource;
    }

    private static RoomBackgroundDO catalog() {
        RoomBackgroundDO row = new RoomBackgroundDO();
        row.setId(2L);
        row.setName("Night");
        row.setObjectKey(BACKGROUND_KEY);
        row.setEnabled(1);
        return row;
    }

    private static RoomInfoDO room(long id, String coverKey) {
        RoomInfoDO row = new RoomInfoDO();
        row.setId(id);
        row.setRoomNo("4829173");
        row.setOwnerUserId("37261948");
        row.setRoomName("Night Talk");
        row.setCoverKey(coverKey);
        row.setCountryCode("SA");
        row.setAccessType("OPEN");
        row.setSeatCount(12);
        row.setStatus(RoomStatus.ACTIVE.name());
        row.setCreated(LocalDateTime.of(2026, 12, 14, 12, 0));
        return row;
    }
}
