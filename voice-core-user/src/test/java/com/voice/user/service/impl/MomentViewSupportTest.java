package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.CursorCodec;
import com.voice.user.dao.UserMomentLikeMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.UserRelationStatus;
import com.voice.user.model.MomentQuery;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 动态列表能否关注作者。
 *
 * @author scx
 */
class MomentViewSupportTest {
    /** 关系动态不能用作者参数代替登录人。 */
    @Test
    void requiresViewerForRelationFeeds() {
        var service = new MomentServiceImpl();
        var query = new MomentQuery();
        query.setUserId("12345678");
        assertEquals(ErrorCode.UNAUTHORIZED, assertThrows(BizException.class, () -> service.following(query)).errorCode());
        assertEquals(ErrorCode.UNAUTHORIZED, assertThrows(BizException.class, () -> service.friends(query)).errorCode());
    }

    /** 关注和好友分别按登录人查询，游标只取动态主键，空页不生成下一页。 */
    @Test
    void pagesFollowingAndFriendsIndependently() {
        var mapper = mock(UserMomentMapper.class);
        var views = new MomentViewSupport();
        ReflectionTestUtils.setField(views, "moments", mapper);
        ReflectionTestUtils.setField(views, "rows", new MomentRowSupport());
        var service = new MomentServiceImpl();
        ReflectionTestUtils.setField(service, "views", views);
        var query = new MomentQuery();
        query.setViewerUserId("01234567");
        var following = service.following(query);
        assertTrue(following.items().isEmpty());
        assertNull(following.nextCursor());
        verify(mapper).listFollowing("01234567", null, 21);

        query.setCursor(CursorCodec.encode(LocalDateTime.of(2026, 12, 18, 9, 0), 42L));
        query.setSize(10);
        assertNull(service.friends(query).nextCursor());
        verify(mapper).listFriends("01234567", 42L, 11);
    }

    /** 好友动态按查询时的好友身份组装，仍需独立读取本人的点赞状态。 */
    @Test
    void friendsFeedDoesNotReloadFollowEdges() {
        var views = new MomentViewSupport();
        var mapper = mock(UserMomentMapper.class);
        var likes = mock(UserMomentLikeMapper.class);
        var rows = mock(MomentRowSupport.class);
        var relations = mock(RelationListSupport.class);
        ReflectionTestUtils.setField(views, "moments", mapper);
        ReflectionTestUtils.setField(views, "likes", likes);
        ReflectionTestUtils.setField(views, "rows", rows);
        ReflectionTestUtils.setField(views, "relations", relations);
        var row = new UserMomentDO();
        row.setId(42L);
        row.setUserId("2");
        row.setCommentCount(3);
        when(mapper.listFriends("01234567", null, 21)).thenReturn(List.of(row));
        when(rows.wrap(List.of(row), "01234567")).thenReturn(new MomentRowSupport.MomentRows(
                List.of(row), Map.of("2", author(2L, AccountStatus.NORMAL)), Map.of(), 0, 0, 1));
        when(likes.listLikedMomentIds("01234567", List.of(42L))).thenReturn(List.of(42L));

        var item = views.pageFriends("01234567", null, null, "NORMAL").items().getFirst();
        assertEquals(3, item.getCommentCount());
        assertFalse(item.getFollowable());
        assertTrue(item.getLiked());
        verifyNoInteractions(relations);
    }

    @Test
    void strangerCanFollow() {
        assertTrue(MomentViewAssembler.followable("1", "NORMAL", author(2L, AccountStatus.NORMAL), UserRelationStatus.NONE));
        assertTrue(MomentViewAssembler.followable("1", "NORMAL", author(2L, AccountStatus.NORMAL), UserRelationStatus.FOLLOWED));
    }

    @Test
    void anonymousCanFollow() {
        assertTrue(MomentViewAssembler.followable(null, null, author(2L, AccountStatus.NORMAL), UserRelationStatus.NONE));
    }

    /** 匿名广场和登录后的列表都不向游客作者展示关注入口。 */
    @Test
    void guestAuthorIsVisibleButCannotBeFollowed() {
        var guest = author(2L, AccountStatus.NORMAL);
        guest.setAccountType(AccountType.GUEST.name());
        assertTrue(MomentViewAssembler.visibleAuthor(guest));
        assertFalse(MomentViewAssembler.followable(null, null, guest, UserRelationStatus.NONE));
        assertFalse(MomentViewAssembler.followable("1", "NORMAL", guest, UserRelationStatus.FOLLOWED));
    }

    @Test
    void alreadyFollowingOrSelfCannotFollow() {
        UserAccountDO author = author(2L, AccountStatus.NORMAL);
        assertFalse(MomentViewAssembler.followable("2", "NORMAL", author, UserRelationStatus.NONE));
        assertFalse(MomentViewAssembler.followable("1", "NORMAL", author, UserRelationStatus.FOLLOWING));
        assertFalse(MomentViewAssembler.followable("1", "NORMAL", author, UserRelationStatus.FRIEND));
    }

    @Test
    void bannedOrCancelledCannotFollow() {
        assertFalse(MomentViewAssembler.followable("1", "NORMAL", author(2L, AccountStatus.BANNED), UserRelationStatus.NONE));
        assertFalse(MomentViewAssembler.followable(null, null, author(2L, AccountStatus.BANNED), UserRelationStatus.NONE));
        assertFalse(MomentViewAssembler.followable("1", "NORMAL", author(2L, AccountStatus.CANCELLED), UserRelationStatus.NONE));
    }

    @Test
    void incompleteCannotFollowOrBeFollowed() {
        assertFalse(MomentViewAssembler.followable("1", "NORMAL", author(2L, AccountStatus.INCOMPLETE), UserRelationStatus.NONE));
        assertFalse(MomentViewAssembler.followable(null, null, author(2L, AccountStatus.INCOMPLETE), UserRelationStatus.NONE));
        assertFalse(MomentViewAssembler.followable("1", AccountStatus.INCOMPLETE.name(),
                author(2L, AccountStatus.NORMAL), UserRelationStatus.NONE));
        assertFalse(MomentViewAssembler.followable("1", AccountStatus.BANNED.name(),
                author(2L, AccountStatus.NORMAL), UserRelationStatus.NONE));
    }

    @Test
    void missingOrCancelledAuthorIsHiddenFromSquare() {
        assertFalse(MomentViewAssembler.visibleAuthor(null));
        assertFalse(MomentViewAssembler.visibleAuthor(author(2L, AccountStatus.CANCELLED)));
        assertTrue(MomentViewAssembler.visibleAuthor(author(2L, AccountStatus.NORMAL)));
        assertTrue(MomentViewAssembler.visibleAuthor(author(2L, AccountStatus.BANNED)));
    }

    private static UserAccountDO author(long id, AccountStatus status) {
        UserAccountDO account = new UserAccountDO();
        account.setId(id);
        account.setUserId(String.valueOf(id));
        account.setAccountType(AccountType.REGULAR.name());
        account.setStatus(status.name());
        return account;
    }

    /** 同页评论人与被回复用户合并去重，一次加载。 */
    @Test
    void commentsAndTargetsShareOneLookup() {
        var rows = new MomentRowSupport();
        var accounts = mock(com.voice.user.dao.UserAccountMapper.class);
        ReflectionTestUtils.setField(rows, "accounts", accounts);
        var first = new com.voice.user.dataobject.UserMomentCommentDO();
        first.setUserId("10000001");
        first.setReplyToUserId("20000002");
        var second = new com.voice.user.dataobject.UserMomentCommentDO();
        second.setUserId("20000002");
        rows.wrapComments(java.util.List.of(first, second));
        verify(accounts).listMomentProfiles(java.util.List.of("10000001", "20000002"));
        org.mockito.Mockito.verifyNoMoreInteractions(accounts);
    }
}
