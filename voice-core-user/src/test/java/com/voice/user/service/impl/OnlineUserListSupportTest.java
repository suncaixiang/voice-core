package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.common.text.CursorCodec;
import com.voice.config.model.CountryItem;
import com.voice.config.service.CountryService;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.UserRelationStatus;
import com.voice.user.manager.PresenceStore;
import com.voice.user.manager.PresenceStore.OnlineEntry;
import com.voice.user.model.OnlineUserView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 全站在线名单过滤、分页和资料映射回归。
 *
 * @author scx
 */
class OnlineUserListSupportTest {
    /** 请求人只能由登录上下文指定。 */
    private static final String VIEWER = "12345678";
    /** 待验证的列表组装逻辑。 */
    private final OnlineUserListSupport support = new OnlineUserListSupport();
    /** 上线位置快照。 */
    private final PresenceStore store = mock(PresenceStore.class);
    /** 按用户号查询的公开资料。 */
    private final UserAccountMapper accounts = mock(UserAccountMapper.class);
    /** 当前登录人的关注关系。 */
    private final RelationListSupport relations = mock(RelationListSupport.class);
    /** 启用国家。 */
    private final CountryService countries = mock(CountryService.class);

    /** 仅隔离外部存储和关系查询。 */
    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(support, "blacklist", org.mockito.Mockito.mock(com.voice.user.service.UserBlacklistService.class));
        ReflectionTestUtils.setField(support, "accounts", accounts);
        ReflectionTestUtils.setField(support, "relations", relations);
        ReflectionTestUtils.setField(support, "countries", countries);
    }

    /** 账号表返回顺序与 Redis 不同，过期、自己和不可见账号均不占位置。 */
    @Test
    void skipsUnavailableProfilesAndResumesBeforeFirstUnseenMember() {
        var a = profile("01234567");
        var b = profile("23456789");
        var c = profile("34567890");
        var ids = List.of(a.getUserId(), b.getUserId());
        when(store.recentOnline(null, 32)).thenReturn(List.of(new OnlineEntry(6, VIEWER),
                new OnlineEntry(5, ""), new OnlineEntry(4, a.getUserId()), new OnlineEntry(3, "99999999"),
                new OnlineEntry(2, b.getUserId()), new OnlineEntry(1, c.getUserId())));
        when(accounts.listOnlineProfiles(List.of(a.getUserId(), "99999999", b.getUserId(), c.getUserId())))
                .thenReturn(List.of(c, b, a));
        when(relations.relations(VIEWER, ids)).thenReturn(Map.of(a.getUserId(), UserRelationStatus.FRIEND));
        var country = new CountryItem();
        country.setAlpha2("SA");
        country.setFlagKey("sa.png");
        when(countries.enabled()).thenReturn(List.of(country));
        var first = support.list(store, VIEWER, AccountStatus.NORMAL.name(), null, 2);
        assertEquals(ids, first.items().stream().map(OnlineUserView::userId).toList());
        assertFalse(first.items().getFirst().followable());
        assertTrue(first.items().getLast().followable());
        assertEquals("sa.png", first.items().getFirst().countryFlagKey());
        assertEquals(20, first.items().getFirst().age());
        assertEquals("avatar", first.items().getFirst().avatarKey());
        assertEquals(2L, CursorCodec.decode(first.nextCursor()).id());
        verify(relations).relations(VIEWER, ids);
        // 游标对应的用户已离线也能继续读取更早上线的人。
        when(store.recentOnline(2L, 32)).thenReturn(List.of(new OnlineEntry(1, c.getUserId())));
        when(accounts.listOnlineProfiles(List.of(c.getUserId()))).thenReturn(List.of(c));
        var last = support.list(store, VIEWER, AccountStatus.NORMAL.name(), first.nextCursor(), 2);
        assertEquals(c.getUserId(), last.items().getFirst().userId());
        assertNull(last.nextCursor());
    }

    /** 仅正常账号之间允许首次关注或回关。在线但资料未完成的账号仍保留卡片。 */
    @Test
    void showsFollowButtonOnlyForAvailableTargetsNotYetFollowed() {
        var ids = List.of("91000001", "91000002", "91000003", "91000004", "91000005");
        var profiles = ids.stream().map(OnlineUserListSupportTest::profile).toList();
        profiles.getLast().setStatus(AccountStatus.INCOMPLETE.name());
        var rows = IntStream.range(0, ids.size()).mapToObj(i -> new OnlineEntry(10 - i, ids.get(i))).toList();
        when(store.recentOnline(null, 32)).thenReturn(rows);
        when(accounts.listOnlineProfiles(ids)).thenReturn(profiles);
        when(relations.relations(VIEWER, ids)).thenReturn(Map.of(
                ids.get(0), UserRelationStatus.NONE, ids.get(1), UserRelationStatus.FOLLOWED,
                ids.get(2), UserRelationStatus.FOLLOWING, ids.get(3), UserRelationStatus.FRIEND,
                ids.get(4), UserRelationStatus.NONE));

        var page = support.list(store, VIEWER, AccountStatus.NORMAL.name(), null, null);
        assertEquals(List.of(true, true, false, false, false),
                page.items().stream().map(OnlineUserView::followable).toList());
    }

    /** 游客仍在在线列表内，但不能作为关注目标。 */
    @Test
    void guestRemainsVisibleWithoutFollowButton() {
        var guest = profile("01234567");
        guest.setAccountType(AccountType.GUEST.name());
        when(store.recentOnline(null, 32)).thenReturn(List.of(new OnlineEntry(1, guest.getUserId())));
        when(accounts.listOnlineProfiles(List.of(guest.getUserId()))).thenReturn(List.of(guest));
        var page = support.list(store, VIEWER, AccountStatus.NORMAL.name(), null, null);
        assertFalse(page.items().getFirst().followable());
    }

    /** 查看人资料未完成时不查关注关系，也不能把空关系误判成可关注。 */
    @Test
    void incompleteViewerCannotFollowAnyone() {
        var user = profile("01234567");
        when(store.recentOnline(null, 32)).thenReturn(List.of(new OnlineEntry(1, user.getUserId())));
        when(accounts.listOnlineProfiles(List.of(user.getUserId()))).thenReturn(List.of(user));
        var page = support.list(store, VIEWER, AccountStatus.INCOMPLETE.name(), null, null);
        assertFalse(page.items().getFirst().followable());
        verifyNoInteractions(relations);
    }

    /** 大量过期数据要限制单次扫描次数，空页的游标仍指向未查询的位置。 */
    @Test
    void boundedScanCanContinueAfterExpiredEntries() {
        when(store.recentOnline(any(), anyInt())).thenAnswer(call -> {
            Long before = call.getArgument(0);
            long start = before == null ? 1000 : before;
            return IntStream.rangeClosed(1, call.getArgument(1)).mapToObj(i -> new OnlineEntry(start - i, "")).toList();
        });
        var page = support.list(store, VIEWER, AccountStatus.NORMAL.name(), null, 100);
        assertTrue(page.items().isEmpty());
        assertEquals(740L, CursorCodec.decode(page.nextCursor()).id());
        verifyNoInteractions(accounts, relations, countries);
    }

    /** 坏游标和其他列表的游标在访问 Redis 之前拒绝。 */
    @Test
    void rejectsUnrelatedOrMalformedCursors() {
        for (String cursor : List.of("bad!", CursorCodec.encode(AppClock.now(), 1))) {
            var error = assertThrows(BizException.class, () -> support.list(store, VIEWER, AccountStatus.NORMAL.name(), cursor, null));
            assertEquals(ErrorCode.BAD_REQUEST, error.errorCode());
        }
        verifyNoInteractions(store, accounts, relations, countries);
    }

    /** 使用含前导零的字符串用户号，生日固定在年初，避免闰日边界。 */
    private static UserAccountDO profile(String userId) {
        var row = new UserAccountDO();
        row.setUserId(userId);
        row.setAccountType(AccountType.REGULAR.name());
        row.setStatus(AccountStatus.NORMAL.name());
        row.setCountryCode("sa");
        row.setBirthDate(AppClock.today().minusYears(20).withDayOfYear(1).toString());
        row.setAvatarKey("avatar");
        return row;
    }
}
