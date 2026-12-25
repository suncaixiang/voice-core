package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.config.service.UserSettingService;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserMomentCommentMapper;
import com.voice.user.dao.UserMomentImageMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.dataobject.UserMomentImageDO;
import com.voice.user.enums.ReportMessageType;
import com.voice.user.enums.ReportSource;
import com.voice.user.model.ReportSnapshot;
import com.voice.user.model.command.SubmitReportCommand;
import com.voice.user.service.RoomReportSnapshotProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 用户、动态、评论、房间和单条公屏举报的身份及取证边界。
 *
 * @author scx
 */
class ReportSnapshotServiceTest {
    /** 服务端确定作者，忽略表单伪造的消息发送人。 */
    private final ReportSnapshotService snapshots = new ReportSnapshotService();
    /** 房间资料由房间模块提供。 */
    private final RoomReportSnapshotProvider rooms = mock(RoomReportSnapshotProvider.class);
    /** 模拟已发布动态。 */
    private final UserMomentDO moment = new UserMomentDO();
    /** 客户端当前请求。 */
    private final SubmitReportCommand request = new SubmitReportCommand();

    /** 使用一个七位房间号、两个不同用户及一条公开动态。 */
    @BeforeEach
    void setup() {
        request.setReporterUserId("10000001");
        request.setTargetUserId("10000002");
        request.setRoomNo("0123456");
        request.setTargetId("12");
        var accounts = mock(UserAccountMapper.class);
        var account = new UserAccountDO();
        account.setUserId("10000002");
        when(accounts.getByUserId("10000002")).thenReturn(account);
        ReflectionTestUtils.setField(snapshots, "accounts", accounts);
        var display = new ProfileImageDisplayServiceImpl();
        var defaults = mock(UserSettingService.class);
        when(defaults.defaultImage(ImageScene.BACKGROUND, null)).thenReturn("public-default");
        ReflectionTestUtils.setField(display, "settings", defaults);
        ReflectionTestUtils.setField(snapshots, "profileImages", display);
        ReflectionTestUtils.setField(snapshots, "rooms", rooms);
        var moments = mock(UserMomentMapper.class);
        moment.setId(12L);
        moment.setStatus("COMPLETED");
        moment.setUserId("10000003");
        when(moments.selectById(12L)).thenReturn(moment);
        ReflectionTestUtils.setField(snapshots, "moments", moments);
    }

    /** 拒绝图片用占位图，客户端无法伪造作者绕过本人检查。 */
    @Test
    void momentUsesDisplayKeysAndActualAuthor() {
        request.setSource(ReportSource.MOMENT_CARD);
        var images = mock(UserMomentImageMapper.class);
        var hidden = new UserMomentImageDO();
        hidden.setObjectKey("private");
        hidden.setStatus("REJECTED");
        when(images.listByMomentId(12L)).thenReturn(List.of(hidden));
        var settings = mock(UserSettingService.class);
        when(settings.defaultImage(ImageScene.MOMENT, null)).thenReturn("placeholder");
        var rows = new MomentRowSupport();
        ReflectionTestUtils.setField(rows, "userSettings", settings);
        ReflectionTestUtils.setField(snapshots, "rows", rows);
        ReflectionTestUtils.setField(snapshots, "images", images);
        var saved = snapshots.capture(request);
        assertEquals(List.of("placeholder"), saved.getImageKeys());
        assertEquals("10000003", saved.getUserId());
        request.setReporterUserId(moment.getUserId());
        assertThrows(BizException.class, () -> snapshots.capture(request));
        moment.setStatus("DELETED");
        request.setReporterUserId("10000001");
        assertThrows(BizException.class, () -> snapshots.capture(request));
    }

    /** 评论及回复都校验实际内容，无效父动态不能举报。 */
    @Test
    void replyTargetsItsOwnAuthor() {
        request.setSource(ReportSource.MOMENT_COMMENT);
        request.setTargetId("51");
        var comments = mock(UserMomentCommentMapper.class);
        var reply = new UserMomentCommentDO();
        reply.setId(51L);
        reply.setMomentId(12L);
        reply.setUserId("10000004");
        reply.setParentId(50L);
        reply.setStatus("NORMAL");
        when(comments.selectById(51L)).thenReturn(reply);
        ReflectionTestUtils.setField(snapshots, "comments", comments);
        var snapshot = snapshots.capture(request);
        assertEquals("10000004", snapshot.getUserId());
        assertEquals("50", snapshot.getParentId());
        moment.setStatus("FAILED");
        assertThrows(BizException.class, () -> snapshots.capture(request));
    }

    /** 房间菜单比较房主，资料卡比较用户，私聊用户举报不关联房间。 */
    @Test
    void roomAndUserCardUseDifferentOwners() {
        request.setSource(ReportSource.ROOM_MENU);
        request.setTargetId("0123456");
        var room = new ReportSnapshot();
        room.setOwnerUserId(request.getReporterUserId());
        when(rooms.snapshot("0123456")).thenReturn(room);
        assertThrows(BizException.class, () -> snapshots.capture(request));
        request.setTargetId("10000002");
        request.setSource(ReportSource.ROOM_USER_CARD);
        assertEquals("0123456", snapshots.capture(request).getRoomNo());
        verify(rooms).requireActive("0123456");
        request.setSource(ReportSource.PRIVATE_CHAT_USER);
        var saved = snapshots.capture(request);
        assertNull(saved.getRoomNo());
        assertEquals("public-default", saved.getBackgroundKey());
    }

    /** 公屏消息只保留选中的原文并关联真实房号，不能举报自己。 */
    @Test
    void selectedRoomTextStaysUnedited() {
        request.setSource(ReportSource.ROOM_MESSAGE);
        request.setMessageType(ReportMessageType.TEXT);
        request.setMessageContent("  原文\n");
        var snapshot = snapshots.capture(request);
        assertEquals("  原文\n", snapshot.getContent());
        assertEquals(ReportSnapshot.Origin.CLIENT, snapshot.getOrigin());
        verify(rooms).requireActive("0123456");
        request.setReporterUserId(request.getTargetUserId());
        assertThrows(BizException.class, () -> snapshots.capture(request));
        request.setMessageContent(" ");
        assertThrows(BizException.class, () -> snapshots.capture(request));
    }
}
