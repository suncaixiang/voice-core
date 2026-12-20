package com.voice.user.service.impl;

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

    /** 父评论在定位之后已删除，一级与二级回复都不能继续插入。 */
    @Test
    void rechecksRootAfterDeletion() {
        when(comments.selectById(1L)).thenReturn(comment(1L, null));
        when(comments.selectById(2L)).thenReturn(comment(2L, 1L));
        var deleted = comment(1L, null);
        deleted.setStatus("DELETED");
        when(comments.share(7L, 1L)).thenReturn(deleted);
        assertThrows(BizException.class, () -> support.hang(7L, 1L));
        assertThrows(BizException.class, () -> support.hang(7L, 2L));
    }

    /** 回复目标必须仍在同一根评论下，读取顺序固定。 */
    @Test
    void locksRootBeforeReply() {
        var reply = comment(2L, 1L);
        when(comments.selectById(2L)).thenReturn(reply);
        when(comments.share(7L, 1L)).thenReturn(comment(1L, null));
        when(comments.share(7L, 2L)).thenReturn(reply);
        assertEquals(1L, support.hang(7L, 2L).getParentId());
        var ordered = inOrder(comments);
        ordered.verify(comments).share(7L, 1L);
        ordered.verify(comments).share(7L, 2L);
        reply.setStatus("DELETED");
        assertThrows(BizException.class, () -> support.hang(7L, 2L));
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
