package com.voice.user.service.impl;

import com.voice.user.service.UserBlacklistService;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.config.service.SensitiveWordService;
import com.voice.user.model.command.CreateMomentCommentCommand;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.dao.UserMomentCommentMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.enums.MomentCommentDeleteRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 评论写入必须在定位后重新校验当前记录，删除只按根记录的实际迁移扣减。
 *
 * @author scx
 */
class MomentCommentConcurrencyTest {
    /** 动态计数入口。 */
    private final UserMomentMapper moments = mock(UserMomentMapper.class);
    /** 模拟定位和锁内当前读返回不同结果。 */
    private final UserMomentCommentMapper comments = mock(UserMomentCommentMapper.class);
    /** 两个删除入口复用的写入逻辑。 */
    private final MomentCommentWriter support = new MomentCommentWriter();

    /** 注入可控的行锁读取结果。 */
    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(support, "moments", moments);
        ReflectionTestUtils.setField(support, "commentMapper", comments);
    }

    /** 回复二级评论必须检查实际点击的作者和动态作者，不能借用第三人的楼层跳过检查。 */
    @Test
    void verifiesBothAuthorsBeforeLockingContent() {
        var accounts = mock(UserAccountMapper.class);
        var account = new UserAccountDO();
        account.setUserId("10000001");
        account.setStatus("NORMAL");
        account.setAccountType("REGULAR");
        when(accounts.getByUserId("10000001")).thenReturn(account);
        var blacklist = mock(UserBlacklistService.class);
        ReflectionTestUtils.setField(support, "accounts", accounts);
        ReflectionTestUtils.setField(support, "sensitiveWords", mock(SensitiveWordService.class));
        ReflectionTestUtils.setField(support, "blacklist", blacklist);
        var post = new UserMomentDO();
        post.setId(7L);
        post.setUserId("10000002");
        when(moments.selectById(7L)).thenReturn(post);
        var clicked = comment(2L, 1L);
        clicked.setUserId("10000003");
        clicked.setReplyToUserId("10000004");
        when(comments.selectById(2L)).thenReturn(clicked);
        org.mockito.Mockito.doThrow(new BizException(ErrorCode.INTERACTION_RESTRICTED)).when(blacklist)
                .lockInteraction("10000001", java.util.Set.of("10000002", "10000003"));
        var command = new CreateMomentCommentCommand();
        command.setMomentId(7L);
        command.setParentId(2L);
        command.setUserId("10000001");
        command.setContent("reply");
        assertEquals(ErrorCode.INTERACTION_RESTRICTED,
                assertThrows(BizException.class, () -> support.addComment(command)).errorCode());
        verify(moments, org.mockito.Mockito.never()).share(7L);
        verify(comments, org.mockito.Mockito.never()).insert(any(UserMomentCommentDO.class));
    }

    /** 父评论在定位之后已删除，一级与二级回复都不能继续插入。 */
    @Test
    void rechecksRootAfterDeletion() {
        var deleted = comment(1L, null);
        deleted.setStatus("DELETED");
        when(comments.share(7L, 1L)).thenReturn(deleted);
        assertThrows(BizException.class, () -> support.hang(7L, comment(1L, null)));
        assertThrows(BizException.class, () -> support.hang(7L, comment(2L, 1L)));
    }

    /** 回复目标必须仍在同一根评论下，读取顺序固定。 */
    @Test
    void locksRootBeforeReply() {
        var reply = comment(2L, 1L);
        when(comments.share(7L, 1L)).thenReturn(comment(1L, null));
        when(comments.share(7L, 2L)).thenReturn(reply);
        assertEquals(1L, support.hang(7L, comment(2L, 1L)).getParentId());
        var ordered = inOrder(comments);
        ordered.verify(comments).share(7L, 1L);
        ordered.verify(comments).share(7L, 2L);
        reply.setStatus("DELETED");
        assertThrows(BizException.class, () -> support.hang(7L, comment(2L, 1L)));
    }

    /** 新回复先提交后由关系条件批量覆盖，两个删除请求只能扣一次。 */
    @Test
    void rootDeletionIsIdempotent() {
        var root = comment(1L, null);
        when(comments.markDeleted(eq(7L), eq(1L), any(), any(), any())).thenReturn(1, 0);
        support.softDelete(root, "11", MomentCommentDeleteRole.SELF);
        support.softDelete(root, "22", MomentCommentDeleteRole.ADMIN);
        var ordered = inOrder(moments, comments);
        ordered.verify(moments).lockForUpdate(7L);
        ordered.verify(comments).markDeleted(eq(7L), eq(1L), any(), eq("SELF"), eq("11"));
        ordered.verify(comments).deleteReplies(eq(7L), eq(1L), any(), eq("SELF"), eq("11"));
        verify(moments).decrementCommentCount(7L);
        verify(comments).deleteReplies(eq(7L), eq(1L), any(), any(), any());
    }

    /** 构造同一动态的有效评论。 */
    private static UserMomentCommentDO comment(Long id, Long parent) {
        var row = new UserMomentCommentDO();
        row.setId(id);
        row.setMomentId(7L);
        row.setParentId(parent);
        row.setStatus("NORMAL");
        return row;
    }

    /** 本人同时是动态作者时优先按本人记录，楼主代删和后台代删分别保留真实身份。 */
    @Test
    void deletionRetainsOperatorRole() {
        var moment = new UserMomentDO();
        moment.setUserId("owner");
        when(moments.selectById(7L)).thenReturn(moment);
        var own = comment(1L, null);
        own.setUserId("owner");
        var other = comment(2L, 1L);
        other.setUserId("other");
        when(comments.selectById(1L)).thenReturn(own);
        when(comments.selectById(2L)).thenReturn(other);
        support.deleteCommentByApp(1L, "owner");
        support.deleteCommentByApp(2L, "owner");
        support.deleteCommentByAdmin(2L, 123L);
        verify(comments).markDeleted(eq(7L), eq(1L), any(), eq("SELF"), eq("owner"));
        verify(comments).markDeleted(eq(7L), eq(2L), any(), eq("MOMENT_OWNER"), eq("owner"));
        verify(comments).markDeleted(eq(7L), eq(2L), any(), eq("ADMIN"), eq("123"));
    }

    /** 无权限的 App 用户不能进入加锁和写入流程。 */
    @Test
    void cannotDeleteAsBystander() {
        var moment = new UserMomentDO();
        moment.setUserId("owner");
        var row = comment(1L, null);
        row.setUserId("other");
        when(comments.selectById(1L)).thenReturn(row);
        when(moments.selectById(7L)).thenReturn(moment);
        assertEquals(ErrorCode.FORBIDDEN,
                assertThrows(BizException.class, () -> support.deleteCommentByApp(1L, "reader")).errorCode());
        verify(moments, org.mockito.Mockito.never()).lockForUpdate(7L);
        verify(comments, org.mockito.Mockito.never()).markDeleted(eq(7L), eq(1L), any(), any(), any());
    }
}
