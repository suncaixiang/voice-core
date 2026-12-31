package com.voice.room.service.impl;

import com.voice.user.enums.UserBlacklistAction;
import com.voice.user.model.UserBlacklistChangedEvent;
import com.voice.room.enums.RoomEventType;
import com.voice.room.enums.RoomInfoField;
import com.voice.room.enums.RoomOperationType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.user.model.MediaReviewDecision;
import com.voice.user.dao.MediaChangeRequestMapper;
import com.voice.user.model.RoomCoverImage;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.dataobject.MediaChangeRequestDO;
import com.voice.user.service.MediaResourceService;
import com.voice.infrastructure.media.ImageScene;
import com.voice.room.dataobject.RoomOperationLogDO;
import com.voice.room.dao.RoomOperationLogMapper;
import com.voice.room.model.command.RoomInfoCommand;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.dao.RoomBlacklistMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.config.service.SensitiveWordService;
import com.voice.common.error.BizException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.util.ReflectionTestUtils.setField;

/**
 * 房间资料、独立麦位设置和黑名单权限回归。
 *
 * @author scx
 */
class RoomManagementTest {
    /** 房主的已确认会话。 */
    private final RoomSessionCommand owner = new RoomSessionCommand("0123456", "12345678", "login", "sid", "REGULAR", "NORMAL");
    /** 当前房间。 */
    private final RoomInfoDO room = new RoomInfoDO();
    /** 锁内鉴权。 */
    private final RoomAccessPolicy access = mock(RoomAccessPolicy.class);
    /** 资料写入。 */
    private final RoomInfoMapper rooms = mock(RoomInfoMapper.class);
    /** 操作日志。 */
    private final RoomOperationLogService history = mock(RoomOperationLogService.class);

    /** 初始化当前角色和房间。 */
    @BeforeEach
    void setup() {
        room.setRoomNo(owner.roomNo());
        room.setOwnerUserId(owner.userId());
        when(access.lockManagedRoom(owner)).thenReturn(room);
    }

    /** 组合表情按可见字符校验，屏蔽后和历史短名称都能再次编辑。 */
    @Test
    void textLimitsAndMaskedNames() {
        var words = mock(SensitiveWordService.class);
        when(words.masker()).thenReturn(text -> "test".equals(text) ? "**" : text);
        var support = new RoomInfoSupport(null, words);
        String emoji = "👍🏽";
        org.junit.jupiter.api.Assertions.assertEquals(emoji.repeat(30), support.name(emoji.repeat(30)));
        org.junit.jupiter.api.Assertions.assertEquals(emoji.repeat(200), support.introduction(emoji.repeat(200)));
        org.junit.jupiter.api.Assertions.assertEquals(emoji.repeat(300), support.announcement(emoji.repeat(300)));
        org.junit.jupiter.api.Assertions.assertEquals("****", support.name("test"));
        org.junit.jupiter.api.Assertions.assertEquals("**", RoomInfoSupport.historicalName("**"));
        assertThrows(BizException.class, () -> support.name("**"));
        assertThrows(BizException.class, () -> support.announcement(emoji.repeat(301)));
    }

    /** 列表查询不占房间写锁，读取当前页目标资料后按原顺序返回。 */
    @Test
    void blacklistPageDoesNotLockRoom() {
        var service = new RoomBlacklistServiceImpl();
        var blocks = mock(RoomBlacklistMapper.class);
        var accounts = mock(com.voice.user.dao.UserAccountMapper.class);
        setField(service, "access", access);
        setField(service, "blocks", blocks);
        setField(service, "accounts", accounts);
        var item = new com.voice.room.dataobject.RoomBlacklistDO();
        item.setId(1L);
        item.setCreated(java.time.LocalDateTime.now());
        item.setUserId("87654321");
        item.setOperatorUserId(owner.userId());
        when(blocks.page(owner.roomNo(), null, 2)).thenReturn(java.util.List.of(item, item));
        var page = service.list(owner, null, 1);
        verify(access).requireManagedRoom(owner);
        verify(access, org.mockito.Mockito.never()).lockManagedRoom(owner);
        verify(accounts).listRoomProfiles(java.util.List.of("87654321"));
        assertNotNull(page.nextCursor());
        assertNull(page.items().getFirst().nickname());
    }

    /** 沿用封面时无需访问审核，空值清掉原有公告和简介。 */
    @Test
    void clearsOptionalFieldsOnly() {
        var service = new RoomInfoServiceImpl();
        var words = mock(SensitiveWordService.class);
        when(words.masker()).thenReturn(java.util.function.UnaryOperator.identity());
        setField(service, "userTransactionManager", mock(org.springframework.transaction.PlatformTransactionManager.class));
        setField(service, "access", access);
        setField(service, "rooms", rooms);
        var publisher = mock(RoomEventPublisher.class);
        setField(service, "publisher", publisher);
        setField(service, "history", history);
        setField(service, "sensitiveWords", words);
        room.setCoverKey("original");
        room.setRoomName("Night");
        var command = new RoomInfoCommand();
        command.setCoverKey("original");
        var modified = java.time.LocalDateTime.of(2026, 12, 18, 9, 30);
        room.setModified(modified);
        when(rooms.updateInfo(org.mockito.ArgumentMatchers.any())).thenReturn(1);
        command.setRoomName("Night");
        command.setIntroduction(" ");
        service.update(owner, command);
        verifyNoInteractions(rooms, history, publisher);
        room.setIntroduction("old");
        room.setAnnouncement("old");
        command.setCoverKey(null);
        service.update(owner, command);
        var saved = ArgumentCaptor.forClass(RoomInfoDO.class);
        verify(rooms).updateInfo(saved.capture());
        org.junit.jupiter.api.Assertions.assertEquals(modified, saved.getValue().getModified());
        verify(publisher).changed(owner.roomNo(), RoomInfoField.INTRODUCTION, RoomInfoField.ANNOUNCEMENT);
        org.junit.jupiter.api.Assertions.assertEquals("original", saved.getValue().getCoverKey());
        assertNull(saved.getValue().getIntroduction());
        assertNull(saved.getValue().getAnnouncement());
        command.setAnnouncement("😀".repeat(301));
        assertThrows(BizException.class, () -> service.update(owner, command));
    }

    /** 换图日志记录原图键，发布端仅接收可展示的封面地址字段。 */
    @Test
    void keepsOriginalCoverInAuditOnly() throws Exception {
        var service = new RoomInfoServiceImpl();
        var words = mock(SensitiveWordService.class);
        var resources = mock(com.voice.user.service.MediaResourceService.class);
        var reviews = mock(com.voice.user.service.MediaReviewService.class);
        var publisher = mock(RoomEventPublisher.class);
        var log = new RoomOperationLogService();
        var mapper = mock(RoomOperationLogMapper.class);
        var json = new ObjectMapper();
        setField(log, "logs", mapper);
        setField(log, "json", json);
        setField(service, "access", access);
        setField(service, "rooms", rooms);
        setField(service, "publisher", publisher);
        setField(service, "history", log);
        setField(service, "resources", resources);
        var changes = mock(MediaChangeRequestMapper.class);
        setField(service, "covers", new RoomCoverWriter(changes, resources, reviews));
        setField(service, "sensitiveWords", words);
        setField(service, "userTransactionManager", mock(org.springframework.transaction.PlatformTransactionManager.class));
        when(words.masker()).thenReturn(java.util.function.UnaryOperator.identity());
        room.setRoomName("Night");
        room.setCoverKey("original");
        var pending = new RoomCoverImage();
        pending.setStatus(MediaResourceStatus.REVIEWING);
        pending.setResourceId(51L);
        pending.setPreviousKey("published");
        pending.setSubmitter("87654321");
        when(resources.listCovers(java.util.List.of("original"))).thenReturn(java.util.List.of(pending));
        var command = new RoomInfoCommand();
        command.setRoomName("Night");
        command.setCoverKey("room-cover/20261220/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png");
        var cover = new com.voice.user.dataobject.MediaResourceDO();
        cover.setStatus("UPLOADED");
        cover.setObjectKey(command.getCoverKey());
        cover.setId(52L);
        when(resources.find(com.voice.infrastructure.media.ImageScene.ROOM_COVER, command.getCoverKey())).thenReturn(cover);
        when(rooms.updateInfo(org.mockito.ArgumentMatchers.any())).thenReturn(1);
        service.update(owner, command);
        verify(reviews).open(cover);
        verifyNoInteractions(publisher);
        var saved = ArgumentCaptor.forClass(RoomInfoDO.class);
        verify(rooms).updateInfo(saved.capture());
        org.junit.jupiter.api.Assertions.assertEquals(command.getCoverKey(), saved.getValue().getCoverKey());
        verify(changes).cancelCover(51L);
        var application = ArgumentCaptor.forClass(MediaChangeRequestDO.class);
        verify(changes).insert(application.capture());
        org.junit.jupiter.api.Assertions.assertEquals(owner.userId(), application.getValue().getUserId());
        org.junit.jupiter.api.Assertions.assertEquals("published", application.getValue().getPreviousKey());
        var entry = ArgumentCaptor.forClass(RoomOperationLogDO.class);
        verify(mapper).insert(entry.capture());
        org.junit.jupiter.api.Assertions.assertEquals(json.createObjectNode().put("coverKey", "original"),
                json.readTree(entry.getValue().getBeforeData()));
        org.junit.jupiter.api.Assertions.assertEquals(json.createObjectNode().put("coverKey", command.getCoverKey()),
                json.readTree(entry.getValue().getAfterData()));
    }

    /** 词表只加载一次，原短名在等待期间变化时不能覆盖新名称。 */
    @Test
    void filtersBeforeLockAndRechecksShortName() {
        var service = new RoomInfoServiceImpl();
        var words = mock(SensitiveWordService.class);
        var manager = mock(org.springframework.transaction.PlatformTransactionManager.class);
        setField(service, "userTransactionManager", manager);
        setField(service, "sensitiveWords", words);
        setField(service, "access", access);
        when(words.masker()).thenReturn(java.util.function.UnaryOperator.identity());
        room.setRoomName("NewName");
        var command = new RoomInfoCommand();
        command.setRoomName("**");
        command.setIntroduction("one");
        command.setAnnouncement("two");
        command.setCoverKey("old");
        assertThrows(BizException.class, () -> service.update(owner, command));
        var order = org.mockito.Mockito.inOrder(words, manager, access);
        order.verify(words).masker();
        order.verify(manager).getTransaction(org.mockito.ArgumentMatchers.any());
        order.verify(access).lockManagedRoom(owner);
        verify(words).masker();
    }

    /** 按锁内更新时间更新未命中时终止操作，不记录成功日志或发布通知。 */
    @Test
    void rejectsMissedUpdateWithoutSideEffects() {
        var service = new RoomInfoServiceImpl();
        var words = mock(SensitiveWordService.class);
        var publisher = mock(RoomEventPublisher.class);
        setField(service, "access", access);
        setField(service, "rooms", rooms);
        setField(service, "sensitiveWords", words);
        setField(service, "history", history);
        setField(service, "publisher", publisher);
        room.setModified(java.time.LocalDateTime.of(2026, 12, 18, 9, 30));
        room.setCoverKey("original");
        room.setRoomName("Night");
        var command = new RoomInfoCommand();
        command.setRoomName("Morning");
        when(words.masker()).thenReturn(java.util.function.UnaryOperator.identity());
        setField(service, "userTransactionManager", mock(org.springframework.transaction.PlatformTransactionManager.class));
        when(rooms.updateInfo(org.mockito.ArgumentMatchers.any())).thenReturn(0);
        var conflict = assertThrows(BizException.class, () -> service.update(owner, command));
        org.junit.jupiter.api.Assertions.assertEquals(com.voice.common.error.ErrorCode.CONFLICT, conflict.errorCode());
        verifyNoInteractions(history, publisher);
    }

    /** 新图拒绝或旧图被人工撤回都需要通知公开地址失效。 */
    @Test
    void rejectionBroadcastsPublicChange() {
        var service = new RoomCoverReviewServiceImpl();
        var publisher = mock(RoomEventPublisher.class);
        var changes = mock(MediaChangeRequestMapper.class);
        var resources = mock(MediaResourceService.class);
        setField(service, "rooms", rooms);
        setField(service, "changes", changes);
        setField(service, "resources", resources);
        setField(service, "history", history);
        setField(service, "publisher", publisher);
        when(rooms.lockByPreviousCover("old")).thenReturn(owner.roomNo());
        when(resources.complete(1L, false)).thenReturn(MediaResourceStatus.PASSED);
        service.complete(new MediaReviewDecision(11L, 1L, false, "old", 9L));
        verify(publisher).changed(owner.roomNo(), RoomInfoField.COVER_URL);
        // 另一间房的新封面被直接拒绝，原先对外展示的旧图不再使用。
        var change = new MediaChangeRequestDO();
        change.setPreviousKey("published");
        change.setStatus("REVIEWING");
        when(changes.lockCover(12L, 2L)).thenReturn(change);
        when(rooms.lockByCover("new")).thenReturn("7654321");
        var previous = new com.voice.user.dataobject.MediaResourceDO();
        previous.setStatus("PASSED");
        when(resources.find(ImageScene.ROOM_COVER, "published")).thenReturn(previous);
        when(resources.complete(2L, false)).thenReturn(MediaResourceStatus.REVIEWING);
        service.complete(new MediaReviewDecision(12L, 2L, false, "new", null));
        verify(publisher).changed("7654321", RoomInfoField.COVER_URL);
    }

    /** 密码日志不含口令，人工审核仅刷新仍在使用的封面。 */
    @Test
    void logsOnlyCurrentCoverAndNeverStoresPassword() {
        var log = new RoomOperationLogService();
        var mapper = mock(RoomOperationLogMapper.class);
        var publisher = mock(RoomEventPublisher.class);
        var listener = new RoomCoverReviewServiceImpl();
        var changes = mock(MediaChangeRequestMapper.class);
        var resources = mock(MediaResourceService.class);
        setField(listener, "resources", resources);
        setField(listener, "changes", changes);
        setField(listener, "rooms", rooms);
        setField(listener, "history", log);
        setField(log, "logs", mapper);
        setField(listener, "publisher", publisher);
        setField(log, "json", new ObjectMapper());
        room.setPasswordHash("private");
        log.record(room, owner.userId(), RoomOperationType.CHANGE_PASSWORD, null, null);
        var cancelled = new MediaChangeRequestDO();
        cancelled.setStatus("CANCELLED");
        when(changes.lockCover(11L, 1L)).thenReturn(cancelled);
        listener.complete(new MediaReviewDecision(11L, 1L, true, "old", null));
        assertThrows(BizException.class, () -> listener.complete(new MediaReviewDecision(11L, 1L, true, "old", 9L)));
        verifyNoInteractions(publisher, resources);
        when(rooms.lockByCover("new")).thenReturn(owner.roomNo());
        when(resources.complete(2L, false)).thenReturn(MediaResourceStatus.PASSED);
        listener.complete(new MediaReviewDecision(12L, 2L, false, "new", 9L));
        verify(publisher).changed(owner.roomNo(), RoomInfoField.COVER_URL);
        var records = ArgumentCaptor.forClass(RoomOperationLogDO.class);
        verify(mapper, org.mockito.Mockito.times(2)).insert(records.capture());
        var password = records.getAllValues().getFirst();
        org.junit.jupiter.api.Assertions.assertEquals("OWNER", password.getOperatorRole());
        assertNull(password.getAfterData());
        assertNull(password.getBeforeData());
        var review = records.getValue();
        org.junit.jupiter.api.Assertions.assertEquals(9L, review.getOperatorAdminId());
    }

    /** 自由上麦也能单独修改排麦方式，非法枚举不会写入其他字段。 */
    @Test
    void independentSeatSettings() {
        var service = new RoomSeatSettingServiceImpl();
        setField(service, "access", access);
        setField(service, "rooms", rooms);
        var publisher = mock(RoomEventPublisher.class);
        setField(service, "publisher", publisher);
        setField(service, "history", history);
        room.setSeatMode("FREE");
        room.setQueueMode("AUTO");
        room.setSeatCount(6);
        service.updateQueueMode(owner, "MANUAL");
        service.updateSeatMode(owner, "FREE");
        assertThrows(BizException.class, () -> service.updateSeatCount(owner, 8));
        assertThrows(BizException.class, () -> service.updateSeatMode(owner, "AUTO"));
        assertThrows(BizException.class, () -> service.updateQueueMode(owner, "FREE"));
        verify(rooms).updateQueueMode(owner.roomNo(), "MANUAL");
        verify(history).recordField(room, owner.userId(), RoomOperationType.UPDATE_QUEUE_MODE,
                RoomInfoField.QUEUE_MODE, "AUTO", "MANUAL");
        verify(publisher).changed(owner.roomNo(), RoomInfoField.QUEUE_MODE);
        verifyNoMoreInteractions(rooms, history, publisher);
    }

    /** 已互拉时第二位房主也须移除对方，解除时不能恢复管理员或把成员加回。 */
    @Test
    void personalBlockAppliesToOwnerDirectionEvenOnSecondBlock() {
        var listener = new RoomUserBlacklistListener();
        var cache = mock(RoomBlacklistStore.class);
        var snapshots = mock(RoomSnapshots.class);
        var revoke = mock(RoomBlockAdminRemoval.class);
        var removals = mock(RoomRemovalService.class);
        setField(listener, "rooms", rooms);
        setField(listener, "cache", cache);
        setField(listener, "snapshots", snapshots);
        setField(listener, "admins", revoke);
        setField(listener, "removals", removals);
        String target = "87654321";
        when(rooms.activeByOwner(owner.userId())).thenReturn(java.util.List.of(room));
        when(snapshots.sessionInRoom(owner.roomNo(), target)).thenReturn("pending");
        listener.changed(new UserBlacklistChangedEvent(owner.userId(), target, UserBlacklistAction.ADD, false));
        listener.changed(new UserBlacklistChangedEvent(owner.userId(), target, UserBlacklistAction.REMOVE, false));
        verify(cache, org.mockito.Mockito.times(2)).invalidate(owner.roomNo());
        verify(revoke).revoke(room, owner.userId(), target);
        verify(removals).enqueue(owner.roomNo(), target, "pending", RoomEventType.ROOM_FORCED_LEAVE);
        verify(removals).finishPending(owner.roomNo(), target);
    }

    /** 管理员不能拉黑房主和其他管理员，房主拉黑管理员会一并撤权。 */
    @Test
    void onlyOwnerCanBlockAdmin() {
        var service = new RoomBlacklistServiceImpl();
        var events = mock(RoomEventPublisher.class);
        var revoke = new RoomBlockAdminRemoval();
        setField(service, "adminRemoval", revoke);
        setField(revoke, "history", history);
        setField(revoke, "publisher", events);
        var snapshots = mock(RoomSnapshots.class);
        var roleCache = mock(RoomRoleCache.class);
        var blocks = mock(RoomBlacklistMapper.class);
        var admins = mock(RoomAdminMapper.class);
        var cache = mock(RoomBlacklistStore.class);
        setField(service, "access", access);
        setField(service, "snapshots", snapshots);
        setField(revoke, "roleCache", roleCache);
        setField(revoke, "admins", admins);
        setField(service, "blocks", blocks);
        setField(service, "history", history);
        var removals = mock(RoomRemovalService.class);
        setField(service, "removals", removals);
        when(snapshots.onlineSession(owner.roomNo(), "87654321")).thenReturn("sid");
        setField(service, "cache", cache);
        var manager = new RoomSessionCommand(owner.roomNo(), "12345679", "login", "sid", "REGULAR", "NORMAL");
        when(access.lockManagedRoom(manager)).thenReturn(room);
        String user = "87654321";
        when(snapshots.online(owner.roomNo(), user)).thenReturn(true);
        when(admins.isAdmin(owner.roomNo(), user)).thenReturn(true);
        assertThrows(BizException.class, () -> service.add(manager, owner.userId()));
        assertThrows(BizException.class, () -> service.add(manager, manager.userId()));
        assertThrows(BizException.class, () -> service.add(manager, user));
        assertThrows(BizException.class, () -> service.add(owner, "11111111"));
        verifyNoInteractions(history, cache);
        service.add(owner, user);
        verify(admins).remove(owner.roomNo(), user);
        verify(roleCache).invalidateAdmins(owner.roomNo());
        verify(blocks).add(owner.roomNo(), user, owner.userId());
        verify(removals).enqueue(owner.roomNo(), user, "sid", com.voice.room.enums.RoomEventType.ROOM_BLACKLISTED);
        verify(events).roleChanged(owner.roomNo(), user, com.voice.room.enums.RoomRole.MEMBER);
        verify(cache).invalidate(owner.roomNo());
        when(blocks.remove(owner.roomNo(), user)).thenReturn(1);
        service.remove(manager, user);
        verify(removals).finishPending(owner.roomNo(), user);
        verify(cache, org.mockito.Mockito.times(2)).invalidate(owner.roomNo());
    }
}
