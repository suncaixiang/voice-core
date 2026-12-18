package com.voice.user.service.impl;

import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.model.AdminMomentCommentView;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 运营评论不复用客户端头像字段。
 *
 * @author scx
 */
class AdminMomentSupportTest {
    /** 作者与被回复账号缺失时不能回退到数据库中的原始账号标识。 */
    @Test
    void masksMissingAccountsAfterCopy() {
        UserMomentCommentDO row = new UserMomentCommentDO();
        row.setUserId("00000001");
        row.setReplyToUserId("00000002");
        row.setParentId(3L);
        row.setDeletedById("7");
        AdminMomentCommentView admin = AdminMomentSupport.commentView(row, Map.of(), Map.of());
        var app = new MomentViewSupport().commentView(row, Map.of(), Map.of());
        assertNull(admin.getUserId());
        assertNull(admin.getReplyToUserId());
        assertNull(app.getUserId());
        assertNull(app.getReplyToUserId());
        assertEquals(3L, app.getParentId());
        assertEquals("7", admin.getDeletedById());
    }

    @Test
    void adminCommentKeepsAuthorIdWithoutAvatar() {
        UserMomentCommentDO row = new UserMomentCommentDO();
        row.setId(1L);
        row.setMomentId(2L);
        row.setUserId("64517631");
        row.setContent("hello");
        row.setStatus("NORMAL");
        UserAccountDO author = new UserAccountDO();
        author.setId(3L);
        author.setUserId("64517631");
        author.setNickname("Guest");
        author.setAvatarKey("avatar/should-not-appear");
        AdminMomentCommentView view = AdminMomentSupport.commentView(row, Map.of("64517631", author), Map.of());
        assertEquals("64517631", view.getUserId());
        assertEquals("Guest", view.getNickname());
        assertEquals("hello", view.getContent());
        assertNull(view.getDeleteRole());
    }
}
