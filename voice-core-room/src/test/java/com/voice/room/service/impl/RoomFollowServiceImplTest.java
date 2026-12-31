package com.voice.room.service.impl;

import com.voice.common.api.PageResult;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.CursorCodec;
import com.voice.config.model.CountryItem;
import com.voice.config.service.CountryService;
import com.voice.room.service.RoomSettingService;
import com.voice.room.model.RoomSetting;
import com.voice.room.dao.RoomFollowMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomFollowDO;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomStatus;
import com.voice.room.model.RoomFollowerView;
import com.voice.room.model.RoomFollowingRow;
import com.voice.room.model.RoomListQuery;
import com.voice.room.model.RoomView;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.model.RoomCoverImage;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.service.MediaResourceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 缺资料、已解散不能关注、二次关注幂等、取关无边成功、名单不含已解散、关注人排除已注销。
 *
 * @author scx
 */
class RoomFollowServiceImplTest {
    /** 合法的房间封面对象键。 */
    private static final String COVER_KEY = "room-cover/20261214/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.jpg";

    private final RoomFollowMapper follows = mock(RoomFollowMapper.class);
    private final RoomInfoMapper rooms = mock(RoomInfoMapper.class);
    /** 模拟本页房间的已确认人数和头像候选。 */
    private final RoomSnapshots snapshots = mock(RoomSnapshots.class);
    private final UserAccountMapper accounts = mock(UserAccountMapper.class);
    /** 模拟后台默认封面。 */
    private final RoomSettingService settings = mock(RoomSettingService.class);
    /** 每个测试使用独立的房间设置。 */
    private final RoomSetting defaults = new RoomSetting();
    /** 关注房间复用首页的启用国家配置。 */
    private final CountryService countries = mock(CountryService.class);
    private final MediaResourceService resources = mock(MediaResourceService.class);
    private final RoomFollowServiceImpl service = new RoomFollowServiceImpl();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(service, "admission", org.mockito.Mockito.mock(RoomBlacklistStore.class));
        ReflectionTestUtils.setField(service, "follows", follows);
        ReflectionTestUtils.setField(service, "rooms", rooms);
        when(settings.cached()).thenReturn(defaults);
        var cards = new RoomCardSupport(resources, settings, snapshots,
                mock(com.voice.user.service.ProfileImageDisplayService.class), countries);
        ReflectionTestUtils.setField(cards, "blacklist", mock(com.voice.user.service.UserBlacklistService.class));
        ReflectionTestUtils.setField(service, "cards", cards);
        ReflectionTestUtils.setField(service, "accounts", accounts);
        when(snapshots.previews(List.of("4829173"))).thenReturn(List.of(
                new RoomOnlinePreview("4829173", 4, List.of("11223344"))));
        when(accounts.lockRelationAccount("37261948")).thenReturn(account(AccountType.REGULAR, AccountStatus.NORMAL));
        when(rooms.getByRoomNo("4829173")).thenReturn(room(RoomStatus.ACTIVE));
        when(follows.insertEdge(anyString(), anyString(), any())).thenReturn(1);
        when(resources.listCovers(any())).thenReturn(List.of());
    }

    @Test
    void followWritesEdge() {
        service.follow("37261948", "4829173");
        verify(follows).insertEdge(eq("37261948"), eq("4829173"), any());
    }

    @Test
    void followAllowsOwnRoom() {
        RoomInfoDO own = room(RoomStatus.ACTIVE);
        own.setOwnerUserId("37261948");
        when(rooms.getByRoomNo("4829173")).thenReturn(own);
        service.follow("37261948", "4829173");
        verify(follows).insertEdge(eq("37261948"), eq("4829173"), any());
    }

    @Test
    void followRejectsIncompleteProfile() {
        when(accounts.lockRelationAccount("37261948")).thenReturn(account(AccountType.REGULAR, AccountStatus.INCOMPLETE));
        BizException ex = assertThrows(BizException.class, () -> service.follow("37261948", "4829173"));
        assertEquals(ErrorCode.PROFILE_INCOMPLETE, ex.errorCode());
        verify(follows, never()).insertEdge(anyString(), anyString(), any());
    }

    /** 注销已经提交时，之前通过登录认证的关注请求也必须停止。 */
    @Test
    void cancelledUserCannotFollowRoom() {
        when(accounts.lockRelationAccount("37261948")).thenReturn(account(AccountType.REGULAR, AccountStatus.CANCELLED));
        assertEquals(ErrorCode.UNAUTHORIZED, assertThrows(BizException.class,
                () -> service.follow("37261948", "4829173")).errorCode());
        verify(follows, never()).insertEdge(anyString(), anyString(), any());
    }

    @Test
    void followRejectsGuest() {
        when(accounts.lockRelationAccount("37261948")).thenReturn(account(AccountType.GUEST, AccountStatus.NORMAL));
        BizException ex = assertThrows(BizException.class, () -> service.follow("37261948", "4829173"));
        assertEquals(ErrorCode.GUEST_RESTRICTED, ex.errorCode());
    }

    @Test
    void followRejectsBanned() {
        when(accounts.lockRelationAccount("37261948")).thenReturn(account(AccountType.REGULAR, AccountStatus.BANNED));
        BizException ex = assertThrows(BizException.class, () -> service.follow("37261948", "4829173"));
        assertEquals(ErrorCode.BANNED, ex.errorCode());
        verify(follows, never()).insertEdge(anyString(), anyString(), any());
    }

    @Test
    void followRejectsDissolvedRoom() {
        when(rooms.getByRoomNo("4829173")).thenReturn(room(RoomStatus.DISSOLVED));
        BizException ex = assertThrows(BizException.class, () -> service.follow("37261948", "4829173"));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
        verify(follows, never()).insertEdge(anyString(), anyString(), any());
    }

    @Test
    void followRejectsMissingRoom() {
        when(rooms.getByRoomNo("4829173")).thenReturn(null);
        BizException ex = assertThrows(BizException.class, () -> service.follow("37261948", "4829173"));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
    }

    @Test
    void followIsIdempotentWhenEdgeExists() {
        when(follows.get("37261948", "4829173")).thenReturn(new RoomFollowDO());
        service.follow("37261948", "4829173");
        verify(follows, never()).insertEdge(anyString(), anyString(), any());
    }

    @Test
    void followTreatsDuplicateKeyAsIdempotent() {
        when(follows.insertEdge(anyString(), anyString(), any())).thenThrow(new DuplicateKeyException("uk_user_room"));
        service.follow("37261948", "4829173");
        verify(follows).insertEdge(eq("37261948"), eq("4829173"), any());
    }

    @Test
    void unfollowSucceedsWithoutEdge() {
        when(follows.deleteByPair("37261948", "4829173")).thenReturn(0);
        service.unfollow("37261948", "4829173");
        verify(follows).deleteByPair("37261948", "4829173");
    }

    @Test
    void unfollowSucceedsWhenRoomMissing() {
        when(rooms.getByRoomNo("4829173")).thenReturn(null);
        service.unfollow("37261948", "4829173");
        verify(follows).deleteByPair("37261948", "4829173");
    }

    @Test
    void unfollowDeletesEdgeOfDissolvedRoom() {
        when(rooms.getByRoomNo("4829173")).thenReturn(room(RoomStatus.DISSOLVED));
        when(follows.deleteByPair("37261948", "4829173")).thenReturn(1);
        service.unfollow("37261948", "4829173");
        verify(follows).deleteByPair("37261948", "4829173");
    }

    /** 关注列表只展示未解散的房间，国旗由房间的国家代码决定。 */
    @Test
    void listFollowingOmitsDissolvedRooms() {
        var country = new CountryItem();
        country.setAlpha2("SA");
        country.setFlagKey("admin/sa.png");
        when(countries.enabled()).thenReturn(List.of(country));
        RoomFollowingRow active = following(11L, 101L, COVER_KEY);
        when(follows.listFollowing(eq("37261948"), isNull(), isNull(), eq(21))).thenReturn(List.of(active));
        PageResult<RoomView> page = service.listFollowing("37261948", new RoomListQuery());
        assertEquals(1, page.items().size());
        assertEquals("4829173", page.items().get(0).getRoomNo());
        assertEquals("admin/sa.png", page.items().getFirst().getCountryFlagKey());
        assertNull(page.nextCursor());
        verify(follows).listFollowing("37261948", null, null, 21);
    }

    @Test
    void listFollowingHidesUnpassedCoverAndUsesFollowCursor() {
        defaults.setDefaultRoomCoverKey("admin/default.png");
        RoomFollowingRow first = following(11L, 101L, COVER_KEY);
        RoomFollowingRow extra = following(12L, 100L, COVER_KEY);
        extra.setRoomNo("4829174");
        extra.setFollowedAt(LocalDateTime.of(2026, 12, 14, 11, 0));
        RoomListQuery query = new RoomListQuery();
        query.setSize(1);
        when(follows.listFollowing(eq("37261948"), isNull(), isNull(), eq(2))).thenReturn(List.of(first, extra));
        when(resources.listCovers(any())).thenReturn(List.of(cover(MediaResourceStatus.REVIEWING)));
        PageResult<RoomView> page = service.listFollowing("37261948", query);
        assertEquals(1, page.items().size());
        assertEquals("admin/default.png", page.items().get(0).getCoverKey());
        // 候选账号查不到时只省略头像，关注游标和人数保持不变。
        assertEquals(4, page.items().getFirst().getOnlineCount());
        assertEquals(List.of(), page.items().getFirst().getOnlineAvatarKeys());
        verify(snapshots).previews(List.of("4829173"));
        CursorCodec.Cursor cursor = CursorCodec.decode(page.nextCursor());
        assertEquals(101L, cursor.id());
        assertEquals(LocalDateTime.of(2026, 12, 14, 12, 0), cursor.time());
    }

    @Test
    void listFollowersOmitsCancelledAccounts() {
        RoomFollowerView nora = follower(201L, "11111111", "Nora");
        when(follows.listFollowers(eq("37261948"), eq("4829173"), isNull(), isNull(), eq(21))).thenReturn(List.of(nora));
        var query = new RoomListQuery();
        query.setViewerUserId("37261948");
        PageResult<RoomFollowerView> page = service.listFollowers("4829173", query);
        assertEquals(1, page.items().size());
        assertEquals("11111111", page.items().get(0).getUserId());
        assertEquals("Nora", page.items().get(0).getNickname());
        assertNull(page.nextCursor());
        verify(follows).listFollowers("37261948", "4829173", null, null, 21);
    }

    @Test
    void listFollowersRejectsDissolvedRoom() {
        when(rooms.getByRoomNo("4829173")).thenReturn(room(RoomStatus.DISSOLVED));
        BizException ex = assertThrows(BizException.class, () -> service.listFollowers("4829173", new RoomListQuery()));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
        verify(follows, never()).listFollowers(any(), anyString(), any(), any(), anyInt());
    }

    @Test
    void listFollowersRejectsMissingRoom() {
        when(rooms.getByRoomNo("4829173")).thenReturn(null);
        BizException ex = assertThrows(BizException.class, () -> service.listFollowers("4829173", new RoomListQuery()));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
    }

    private static UserAccountDO account(AccountType type, AccountStatus status) {
        UserAccountDO account = new UserAccountDO();
        account.setUserId("37261948");
        account.setAccountType(type.name());
        account.setStatus(status.name());
        return account;
    }

    private static RoomInfoDO room(RoomStatus status) {
        RoomInfoDO row = new RoomInfoDO();
        row.setId(11L);
        row.setRoomNo("4829173");
        row.setOwnerUserId("18392047");
        row.setRoomName("Night Talk");
        row.setCoverKey(COVER_KEY);
        row.setCountryCode("SA");
        row.setAccessType("OPEN");
        row.setSeatCount(12);
        row.setStatus(status.name());
        return row;
    }

    private static RoomFollowingRow following(long roomId, long followId, String coverKey) {
        RoomFollowingRow row = new RoomFollowingRow();
        row.setId(roomId);
        row.setRoomNo("4829173");
        row.setOwnerUserId("18392047");
        row.setRoomName("Night Talk");
        row.setCoverKey(coverKey);
        row.setCountryCode("SA");
        row.setAccessType("OPEN");
        row.setSeatCount(12);
        row.setStatus(RoomStatus.ACTIVE.name());
        row.setFollowId(followId);
        row.setFollowedAt(LocalDateTime.of(2026, 12, 14, 12, 0));
        return row;
    }

    private static RoomFollowerView follower(long followId, String userId, String nickname) {
        RoomFollowerView view = new RoomFollowerView();
        view.setFollowId(followId);
        view.setUserId(userId);
        view.setNickname(nickname);
        view.setFollowedAt(LocalDateTime.of(2026, 12, 14, 12, 0));
        return view;
    }

    private static RoomCoverImage cover(MediaResourceStatus status) {
        var resource = new RoomCoverImage();
        resource.setObjectKey(COVER_KEY);
        resource.setStatus(status);
        return resource;
    }
}
