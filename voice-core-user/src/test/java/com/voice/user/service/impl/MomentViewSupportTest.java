package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.CursorCodec;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.UserRelationStatus;
import com.voice.user.model.MomentQuery;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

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
        ReflectionTestUtils.setField(views, "accounts", mock(UserAccountMapper.class));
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

    @Test
    void strangerCanFollow() {
        assertTrue(MomentViewSupport.followable("1", author(2L, AccountStatus.NORMAL), UserRelationStatus.NONE));
        assertTrue(MomentViewSupport.followable("1", author(2L, AccountStatus.NORMAL), UserRelationStatus.FOLLOWED));
    }

    @Test
    void anonymousCanFollow() {
        assertTrue(MomentViewSupport.followable(null, author(2L, AccountStatus.NORMAL), UserRelationStatus.NONE));
    }

    @Test
    void alreadyFollowingOrSelfCannotFollow() {
        UserAccountDO author = author(2L, AccountStatus.NORMAL);
        assertFalse(MomentViewSupport.followable("2", author, UserRelationStatus.NONE));
        assertFalse(MomentViewSupport.followable("1", author, UserRelationStatus.FOLLOWING));
        assertFalse(MomentViewSupport.followable("1", author, UserRelationStatus.FRIEND));
    }

    @Test
    void bannedOrCancelledCannotFollow() {
        assertFalse(MomentViewSupport.followable("1", author(2L, AccountStatus.BANNED), UserRelationStatus.NONE));
        assertFalse(MomentViewSupport.followable(null, author(2L, AccountStatus.BANNED), UserRelationStatus.NONE));
        assertFalse(MomentViewSupport.followable("1", author(2L, AccountStatus.CANCELLED), UserRelationStatus.NONE));
    }

    @Test
    void incompleteCannotFollowOrBeFollowed() {
        assertFalse(MomentViewSupport.followable("1", author(2L, AccountStatus.INCOMPLETE), UserRelationStatus.NONE));
        assertFalse(MomentViewSupport.followable(null, author(2L, AccountStatus.INCOMPLETE), UserRelationStatus.NONE));
        assertFalse(MomentViewSupport.followable("1", AccountStatus.INCOMPLETE.name(),
                author(2L, AccountStatus.NORMAL), UserRelationStatus.NONE));
        assertFalse(MomentViewSupport.followable("1", AccountStatus.BANNED.name(),
                author(2L, AccountStatus.NORMAL), UserRelationStatus.NONE));
    }

    @Test
    void missingOrCancelledAuthorIsHiddenFromSquare() {
        assertFalse(MomentViewSupport.visibleAuthor(null));
        assertFalse(MomentViewSupport.visibleAuthor(author(2L, AccountStatus.CANCELLED)));
        assertTrue(MomentViewSupport.visibleAuthor(author(2L, AccountStatus.NORMAL)));
        assertTrue(MomentViewSupport.visibleAuthor(author(2L, AccountStatus.BANNED)));
    }

    private static UserAccountDO author(long id, AccountStatus status) {
        UserAccountDO account = new UserAccountDO();
        account.setId(id);
        account.setUserId(String.valueOf(id));
        account.setStatus(status.name());
        return account;
    }
}
