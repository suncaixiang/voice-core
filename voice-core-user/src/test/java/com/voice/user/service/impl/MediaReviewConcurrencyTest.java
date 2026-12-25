package com.voice.user.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.service.MomentImageReviewService;
import com.voice.user.service.MediaChangeService;
import com.voice.user.service.RoomCoverReviewService;
import com.voice.infrastructure.contentsecurity.enums.ModerationStatus;
import com.voice.infrastructure.contentsecurity.model.ImageModerationResult;
import com.voice.user.dao.MediaReviewRecordMapper;
import com.voice.user.dataobject.MediaReviewRecordDO;
import com.voice.user.service.MediaResourceService;
import com.voice.user.model.MediaReviewDecision;
import com.voice.common.error.BizException;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 机审写回必须服从最新人工结论与领取编号。
 *
 * @author scx
 */
class MediaReviewConcurrencyTest {
    /** 资料、动态及封面的独立业务回调。 */
    private final MediaChangeService changes = mock(MediaChangeService.class);
    /** 按当前封面匹配房间，独立于个人申请。 */
    private final RoomCoverReviewService covers = mock(RoomCoverReviewService.class);
    /** 处理单图关联动态的变更。 */
    private final MomentImageReviewService moments = mock(MomentImageReviewService.class);

    /** 复用生产场景的注册方式。 */
    private List<MediaReviewHandler> handlers(MediaResourceService resources) {
        var config = new MediaReviewHandlers();
        return List.of(config.avatarReview(changes), config.backgroundReview(changes),
                config.momentReview(resources, moments), config.coverReview(covers));
    }

    /** 启动时拒绝重复、缺失以及不参加审核的场景。 */
    @Test
    void validatesReviewRegistry() {
        var registered = new java.util.ArrayList<>(handlers(mock(MediaResourceService.class)));
        assertEquals(4, MediaReviewHandler.index(registered).size());
        registered.add(registered.getFirst());
        assertThrows(IllegalStateException.class, () -> MediaReviewHandler.index(registered));
        registered.removeLast();
        registered.removeLast();
        assertThrows(IllegalStateException.class, () -> MediaReviewHandler.index(registered));
        assertThrows(IllegalStateException.class, () -> new MediaReviewHandler(ImageScene.ADMIN, changes::complete));
    }

    /** 按真实依赖类型装配协调器，后台和客户端必须共享完整注册表。 */
    @Test
    void wiresHandlersAndCoordinator() {
        try (var context = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.registerBean(MediaResourceService.class, () -> mock(MediaResourceService.class));
            context.registerBean(MomentImageReviewService.class, () -> moments);
            context.registerBean(MediaChangeService.class, () -> changes);
            context.registerBean(RoomCoverReviewService.class, () -> covers);
            context.registerBean(MediaReviewRecordMapper.class, () -> mock(MediaReviewRecordMapper.class));
            context.registerBean(com.voice.infrastructure.media.MediaStorageService.class,
                    () -> mock(com.voice.infrastructure.media.MediaStorageService.class));
            context.registerBean(com.voice.infrastructure.contentsecurity.ContentSecurityService.class,
                    () -> mock(com.voice.infrastructure.contentsecurity.ContentSecurityService.class));
            context.registerBean("mediaReviewWorker", TaskExecutor.class, () -> mock(TaskExecutor.class));
            context.registerBean("userTransactionManager", org.springframework.transaction.PlatformTransactionManager.class,
                    () -> mock(org.springframework.transaction.PlatformTransactionManager.class));
            context.register(MediaReviewHandlers.class, MachineReviewWorker.class, HumanReviewBatch.class,
                    MediaReviewOutcomes.class, MediaReviewCoordinator.class, MediaReviewServiceImpl.class);
            context.refresh();
            assertEquals(4, context.getBeansOfType(MediaReviewHandler.class).size());
            assertEquals(1, context.getBeansOfType(MediaReviewCoordinator.class).size());
        }
    }

    /** 验证每一类资源仅触发相应业务处理。 */
    @Test
    void dispatchesOnlyMatchingBusinessUpdates() {
        var resources = mock(MediaResourceService.class);
        var index = MediaReviewHandler.index(handlers(resources));
        var avatar = new MediaReviewDecision(12L, 2L, true, "avatar", null);
        var background = new MediaReviewDecision(13L, 3L, false, "background", 42L);
        var cover = new MediaReviewDecision(11L, 1L, true, "cover", 42L);
        index.get(ImageScene.ROOM_COVER).complete(cover);
        verifyNoInteractions(changes, moments);
        // 换图先校验审核单和申请的绑定，其他场景直接更新资源。
        index.get(ImageScene.AVATAR).complete(avatar);
        index.get(ImageScene.BACKGROUND).complete(background);
        index.get(ImageScene.MOMENT).complete(new MediaReviewDecision(14L, 4L, false, "moment", 42L));
        verify(changes).complete(avatar);
        verify(changes).complete(background);
        verify(moments).onImageReviewed(4L, false);
        verify(covers).complete(cover);
        verify(resources).complete(4L, false);
        org.mockito.Mockito.verifyNoMoreInteractions(resources, changes, moments);
    }

    /** 机审先通过立即展示，人工拒绝时撤回原图，禁止再次人工改判。 */
    @Test
    void humanRejectionOverridesMachineApproval() {
        checkOverride(ModerationStatus.PASS, false);
    }

    /** 机审先拒绝也能人工通过。 */
    @Test
    void humanApprovalOverridesMachineRejection() {
        checkOverride(ModerationStatus.REJECT, true);
    }

    /** 在同一张审核单上验证两次分发的先后顺序。 */
    private void checkOverride(ModerationStatus status, boolean humanPassed) {
        var mapper = mock(MediaReviewRecordMapper.class);
        var outcomes = new MediaReviewOutcomes(handlers(mock(MediaResourceService.class)));
        var service = new MachineReviewWorker(mapper, outcomes);
        var human = new HumanReviewBatch(mapper, outcomes);
        MediaReviewRecordDO row = pending(mapper);
        service.finish(7L, "current", ImageModerationResult.of(status, "", List.of(), "", 1L, ""));
        // 机审完成不能关闭人工待办。
        assertEquals("PENDING", row.getHumanStatus());
        human.decide(List.of(7L), humanPassed, 42L, "复核");
        var order = org.mockito.Mockito.inOrder(changes);
        order.verify(changes).complete(new MediaReviewDecision(7L, 8L, !humanPassed, null, null));
        order.verify(changes).complete(new MediaReviewDecision(7L, 8L, humanPassed, null, 42L));
        assertEquals(status.name(), row.getMachineStatus());
        assertEquals(humanPassed ? "PASS" : "REJECT", row.getHumanStatus());
        assertThrows(BizException.class, () -> human.decide(List.of(7L), !humanPassed, 43L, null));
    }

    /** 人工先拒绝，后到的机审通过仍需保存，但不能恢复原图。 */
    @Test
    void lateApprovalOnlyRecordsMachineFields() {
        var mapper = mock(MediaReviewRecordMapper.class);
        var outcomes = new MediaReviewOutcomes(handlers(mock(MediaResourceService.class)));
        var service = new MachineReviewWorker(mapper, outcomes);
        var human = new HumanReviewBatch(mapper, outcomes);
        MediaReviewRecordDO row = pending(mapper);
        human.decide(List.of(7L), false, 42L, "拒绝");
        service.finish(7L, "current", ImageModerationResult.of(ModerationStatus.PASS, "low", List.of(), "", 1L, ""));
        verify(mapper).finish(row, "current");
        assertEquals("REJECT", row.getHumanStatus());
        assertEquals("PASS", row.getMachineStatus());
        verify(changes).complete(new MediaReviewDecision(7L, 8L, false, null, 42L));
        org.mockito.Mockito.verifyNoMoreInteractions(changes);
    }

    /** 逆序提交同一动态的两张图片，必须先锁齐 A、B 才能触碰动态及资源。 */
    @Test
    void locksEntireBatchBeforeApplyingAnyDecision() {
        var mapper = mock(MediaReviewRecordMapper.class);
        var resources = mock(MediaResourceService.class);
        var outcomes = new MediaReviewOutcomes(handlers(resources));
        var coordinator = new HumanReviewBatch(mapper, outcomes);
        var first = pending(mapper);
        first.setScene("MOMENT");
        var next = new MediaReviewRecordDO();
        next.setId(9L);
        next.setResourceId(10L);
        next.setScene("MOMENT");
        next.setMachineStatus("PENDING");
        next.setHumanStatus("PENDING");
        when(mapper.lock(9L)).thenReturn(next);
        when(mapper.decide(next)).thenReturn(1);
        when(mapper.orderByTarget(java.util.Set.of(7L, 9L))).thenReturn(List.of(9L, 7L));
        coordinator.decide(List.of(9L, 7L, 9L), true, 33L, null);
        var order = org.mockito.Mockito.inOrder(mapper, moments);
        order.verify(mapper).lock(7L);
        order.verify(mapper).lock(9L);
        order.verify(mapper).decide(next);
        order.verify(moments).onImageReviewed(10L, true);
        order.verify(mapper).decide(first);
        order.verify(moments).onImageReviewed(8L, true);
    }

    /** 批中一条已失效时，在任何展示处理之前结束。 */
    @Test
    void invalidSecondReviewDoesNotDispatchFirst() {
        var mapper = mock(MediaReviewRecordMapper.class);
        var outcomes = new MediaReviewOutcomes(handlers(mock(MediaResourceService.class)));
        var coordinator = new HumanReviewBatch(mapper, outcomes);
        pending(mapper);
        assertThrows(BizException.class, () -> coordinator.decide(List.of(7L, 9L), true, 33L, null));
        verifyNoInteractions(changes, moments);
    }

    /** 模拟刚创建的换图审核单及有效机审领取编号。 */
    private static MediaReviewRecordDO pending(MediaReviewRecordMapper mapper) {
        MediaReviewRecordDO row = new MediaReviewRecordDO();
        row.setId(7L);
        row.setResourceId(8L);
        row.setScene("AVATAR");
        row.setMachineStatus("PENDING");
        row.setHumanStatus("PENDING");
        when(mapper.lock(7L)).thenReturn(row);
        when(mapper.finish(row, "current")).thenReturn(1);
        when(mapper.decide(row)).thenReturn(1);
        return row;
    }

    /** 待机审和不可用都不分发展示，人工仍有权决定。 */
    @Test
    void noConclusionKeepsDefaultImage() {
        MediaReviewRecordDO row = pending(mock(MediaReviewRecordMapper.class));
        for (String status : List.of("PENDING", "UNAVAILABLE")) {
            row.setMachineStatus(status);
            org.junit.jupiter.api.Assertions.assertTrue(MediaReviewPolicy.machine(row).isEmpty());
            org.junit.jupiter.api.Assertions.assertTrue(MediaReviewPolicy.canDecide(row));
        }
        row.setMachineStatus("UNKNOWN");
        org.junit.jupiter.api.Assertions.assertFalse(MediaReviewPolicy.canDecide(row));
    }

    /** 提交前不投递，调用方清空列表不影响已登记任务。 */
    @Test
    void submitsDistinctSnapshotOnlyAfterCommit() {
        var coordinator = new MediaReviewCoordinator();
        TaskExecutor worker = mock(TaskExecutor.class);
        ReflectionTestUtils.setField(coordinator, "worker", worker);
        TransactionSynchronizationManager.initSynchronization();
        try {
            var ids = new java.util.ArrayList<>(List.of(7L, 7L, 8L));
            coordinator.submitAfterCommit(ids);
            ids.clear();
            verifyNoInteractions(worker);
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            coordinator.submitAfterCommit(List.of(7L, 8L));
            TransactionSynchronizationManager.getSynchronizations().getLast().afterCommit();
            verify(worker, org.mockito.Mockito.times(2)).execute(org.mockito.ArgumentMatchers.any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    /** 连续扫描不会反复提交已入队的机审单，资源饱和时跳过扫描。 */
    @Test
    void boundedMachineReview() {
        var coordinator = new MediaReviewCoordinator();
        var mapper = mock(MediaReviewRecordMapper.class);
        var queue = new java.util.ArrayDeque<Runnable>();
        ReflectionTestUtils.setField(coordinator, "reviews", mapper);
        ReflectionTestUtils.setField(coordinator, "machine", mock(MachineReviewWorker.class));
        ReflectionTestUtils.setField(coordinator, "worker", (TaskExecutor) queue::add);
        var ids = java.util.stream.LongStream.rangeClosed(1, 21).boxed().toList();
        coordinator.submitAfterCommit(ids);
        coordinator.retryDue();
        verifyNoInteractions(mapper);
        assertEquals(20, queue.size());
        queue.removeFirst().run();
        coordinator.retryDue();
        verify(mapper).due(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(1));
        coordinator.submitAfterCommit(List.of(1L));
        assertEquals(20, queue.size());
    }

    /** 模拟人工先完成、旧租约返回以及当前领取成功。 */
    @Test
    void onlyCurrentPendingReviewMayRejectResource() {
        MediaReviewRecordMapper mapper = mock(MediaReviewRecordMapper.class);
        MediaResourceService resources = mock(MediaResourceService.class);
        var outcomes = new MediaReviewOutcomes(handlers(resources));
        var service = new MachineReviewWorker(mapper, outcomes);
        MediaReviewRecordDO row = new MediaReviewRecordDO();
        row.setId(7L);
        row.setResourceId(8L);
        row.setScene("ROOM_COVER");
        row.setObjectKey("cover");
        row.setMachineStatus("PENDING");
        row.setHumanStatus("PASS");
        when(mapper.lock(7L)).thenReturn(row);
        when(mapper.finish(row, "current")).thenReturn(1);
        var result = ImageModerationResult.of(ModerationStatus.REJECT, "", List.of(), "", 1L, "");
        service.finish(7L, "current", result);
        row.setHumanStatus("PENDING");
        row.setMachineStatus("PENDING");
        service.finish(7L, "expired", result);
        verifyNoInteractions(resources, covers);
        row.setMachineStatus("PENDING");
        service.finish(7L, "current", result);
        verify(covers).complete(new MediaReviewDecision(7L, 8L, false, "cover", null));
    }
}
