package com.voice.user.service.impl;

import com.voice.user.dao.BizOutboxMapper;
import com.voice.user.dataobject.BizOutboxDO;
import com.voice.user.enums.OutboxFrameType;
import com.voice.user.service.UserPresenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证事务提交后的单条投递、并发领取和 Redis 发布失败时的重试。
 *
 * @author scx
 */
class BizOutboxPublisherImplTest {
    private final BizOutboxMapper outbox = mock(BizOutboxMapper.class);
    private final UserPresenceService presence = mock(UserPresenceService.class);
    private final BizOutboxPublisherImpl publisher = new BizOutboxPublisherImpl();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(publisher, "json", new com.fasterxml.jackson.databind.ObjectMapper());
        ReflectionTestUtils.setField(publisher, "outbox", outbox);
        ReflectionTestUtils.setField(publisher, "presence", presence);
        when(outbox.claim(anyLong(), any(), any(), any())).thenReturn(1);
        when(outbox.markSent(anyLong(), any(), any())).thenReturn(1);
    }

    /** App 提交后立即领取本次写入的消息，补偿扫描由 WebSocket 独立负责。 */
    @Test
    void publishesInsertedRowAfterCommitWithoutScanning() {
        // 模拟数据库回填自增主键，提交回调必须直接使用这个编号。
        when(outbox.insertPending(any())).thenAnswer(invocation -> {
            invocation.getArgument(0, BizOutboxDO.class).setId(42L);
            return 1;
        });
        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.enqueue("10000001", OutboxFrameType.USER_FOLLOWED, "{\"type\":\"user_followed\"}");
            verify(outbox).insertPending(any());
            verify(outbox, never()).claim(anyLong(), any(), any(), any());
            verify(presence, never()).publishPush(any());

            // 只触发提交回调，不运行定时任务，确保即时路径独立生效。
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(outbox).claim(eq(42L), any(), any(), any());
            verify(presence).publishPush("10000001|{\"type\":\"user_followed\",\"eventId\":\"42\"}");
            verify(outbox).markSent(eq(42L), any(), any());
            verify(outbox, never()).listPending(anyInt(), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void publishMarksSentAfterRedisOk() {
        BizOutboxDO row = row();
        assertTrue(publisher.publish(row));
        verify(presence).publishPush("9|{\"type\":\"red_dot_changed\",\"eventId\":\"3\"}");
        verify(outbox).markSent(eq(3L), any(), any());
    }

    @Test
    void redisFailureLeavesPending() {
        doThrow(new RuntimeException("redis")).when(presence).publishPush(any());
        assertFalse(publisher.publish(row()));
        verify(outbox).retry(eq(3L), any(), any(), eq(8), eq("RuntimeException"));
        verify(outbox, never()).markSent(anyLong(), any(), any());
    }

    /** 损坏的 JSON 不得投递或标记成功，仍交给出站任务的重试流程。 */
    @Test
    void malformedFrameIsRetriedWithoutPublishing() {
        BizOutboxDO row = row();
        row.setPayload("{");
        assertFalse(publisher.publish(row));
        verify(outbox).retry(eq(3L), any(), any(), eq(8), eq("IllegalStateException"));
        verify(presence, never()).publishPush(any());
        verify(outbox, never()).markSent(anyLong(), any(), any());
    }

    /** 另一实例已领取时不能重复投递。 */
    @Test
    void skipsClaimedRow() {
        when(outbox.claim(anyLong(), any(), any(), any())).thenReturn(0);
        assertFalse(publisher.publish(row()));
        verify(presence, never()).publishPush(any());
    }

    private static BizOutboxDO row() {
        BizOutboxDO row = new BizOutboxDO();
        row.setId(3L);
        row.setUserId("9");
        row.setPayload("{\"type\":\"red_dot_changed\"}");
        return row;
    }
}
