package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.MomentStatus;
import com.voice.user.model.command.CreateMomentCommentCommand;
import com.voice.user.model.command.PublishMomentCommand;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 游客直接调用动态写入业务也不能发帖、点赞或回复。
 *
 * @author scx
 */
class GuestInteractionTest {
    /** 状态为 NORMAL 的游客不能写入动态，历史作者查询仍可读取。 */
    @Test
    void guestCannotPublishLikeOrComment() {
        var guest = new UserAccountDO();
        guest.setUserId("01234567");
        guest.setAccountType(AccountType.GUEST.name());
        guest.setStatus(AccountStatus.NORMAL.name());
        assertEquals(guest, MomentChecks.author(guest));
        var accounts = mock(UserAccountMapper.class);
        when(accounts.getByUserId(guest.getUserId())).thenReturn(guest);
        var service = new MomentServiceImpl();
        var writer = new MomentCommentWriter();
        var moments = mock(UserMomentMapper.class);
        ReflectionTestUtils.setField(service, "accounts", accounts);
        ReflectionTestUtils.setField(service, "moments", moments);
        ReflectionTestUtils.setField(service, "commentWriter", writer);
        ReflectionTestUtils.setField(writer, "accounts", accounts);
        ReflectionTestUtils.setField(writer, "moments", moments);

        // 发帖、评论和回复都应在写入或锁定动态之前拒绝。
        var post = new PublishMomentCommand();
        post.setUserId(guest.getUserId());
        post.setContent("guest");
        assertEquals(ErrorCode.GUEST_RESTRICTED, assertThrows(BizException.class, () -> service.publish(post)).errorCode());
        var comment = new CreateMomentCommentCommand();
        comment.setUserId(guest.getUserId());
        comment.setMomentId(1L);
        comment.setContent("reply");
        assertEquals(ErrorCode.GUEST_RESTRICTED, assertThrows(BizException.class, () -> service.addComment(comment)).errorCode());
        comment.setParentId(2L);
        assertEquals(ErrorCode.GUEST_RESTRICTED, assertThrows(BizException.class, () -> service.addComment(comment)).errorCode());
        verifyNoInteractions(moments);

        // 已发布的动态也不能让游客点赞。
        var visible = new UserMomentDO();
        visible.setStatus(MomentStatus.COMPLETED.name());
        when(moments.selectById(1L)).thenReturn(visible);
        assertEquals(ErrorCode.GUEST_RESTRICTED, assertThrows(BizException.class, () -> service.like(1L, guest.getUserId())).errorCode());
    }
}
