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
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
    /** 手动推进异步队列，验证提交线程不领取任务。 */
    private final java.util.Queue<Runnable> pending = new java.util.ArrayDeque<>();

    /** 捕获任务，与提交线程分开验证。 */
    @org.junit.jupiter.api.BeforeEach
    void captureTasks() {
        var tasks = org.mockito.Mockito.mock(com.voice.user.manager.CommittedTasks.class);
        org.springframework.test.util.ReflectionTestUtils.setField(publisher, "tasks", tasks);
        org.mockito.Mockito.doAnswer(call -> pending.add(call.getArgument(1)))
                .when(tasks).publish(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
    }

    private final BizOutboxMapper outbox = mock(BizOutboxMapper.class);
    private final UserPresenceService presence = mock(UserPresenceService.class);
    /** 实际领取和投递逻辑。 */
    private final BizOutboxDelivery delivery = new BizOutboxDelivery();
    /** 提交后通知入口。 */
    private final BizOutboxPublisherImpl publisher = new BizOutboxPublisherImpl();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(publisher, "delivery", delivery);
        ReflectionTestUtils.setField(delivery, "outbox", outbox);
        ReflectionTestUtils.setField(delivery, "json", new com.fasterxml.jackson.databind.ObjectMapper());
        ReflectionTestUtils.setField(publisher, "outbox", outbox);
        ReflectionTestUtils.setField(delivery, "presence", presence);
        when(outbox.claim(any(), any(), any(), any())).thenReturn(1);
        when(outbox.markSent(any(), any(), any())).thenReturn(1);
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
            verify(outbox, never()).claim(any(), any(), any(), any());
            verify(presence, never()).publishPush(any());

            // 只触发提交回调，不运行定时任务，确保即时路径独立生效。
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(outbox, never()).claim(any(), any(), any(), any());
            pending.remove().run();
            verify(outbox).claim(eq(List.of(42L)), any(), any(), any());
            verify(presence).publishPush("10000001|{\"type\":\"user_followed\",\"eventId\":\"42\"}");
            verify(outbox).markSent(eq(List.of(42L)), any(), any());
            verify(outbox, never()).listPending(anyInt(), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    /** 十个事务持满十条连接再一起提交，领取不能同步争抢第二条连接。 */
    @Test
    void saturatedPoolReleasesConnectionsBeforeClaim() throws Exception {
        var tasks = new com.voice.user.manager.CommittedTasks();
        ReflectionTestUtils.setField(publisher, "tasks", tasks);
        var ready = new java.util.concurrent.CyclicBarrier(10);
        var finished = new java.util.concurrent.CountDownLatch(10);
        try (var pool = new com.zaxxer.hikari.HikariDataSource();
             var workers = java.util.concurrent.Executors.newFixedThreadPool(10)) {
            pool.setJdbcUrl("jdbc:h2:mem:" + java.util.UUID.randomUUID());
            pool.setMaximumPoolSize(10);
            pool.setConnectionTimeout(800);
            var tx = new org.springframework.transaction.support.TransactionTemplate(
                    new org.springframework.jdbc.support.JdbcTransactionManager(pool));
            when(outbox.insertPending(any())).thenAnswer(call -> {
                BizOutboxDO row = call.getArgument(0);
                row.setId(Long.valueOf(row.getUserId()));
                return 1;
            });
            when(outbox.claim(any(), any(), any(), any())).thenAnswer(call -> {
                // 原提交事务仍绑定当前线程时禁止领取。模拟独立领取事务实际借用连接。
                assertFalse(TransactionSynchronizationManager.hasResource(pool));
                return tx.execute(status -> 1);
            });
            when(outbox.markSent(any(), any(), any())).thenAnswer(call -> {
                finished.countDown();
                return 1;
            });
            var writes = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int index = 1; index <= 10; index++) {
                String user = Integer.toString(index);
                writes.add(workers.submit(() -> tx.executeWithoutResult(status -> {
                    publisher.enqueue(user, OutboxFrameType.USER_FOLLOWED, "{}");
                    try {
                        ready.await(5, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (Exception ex) {
                        throw new IllegalStateException(ex);
                    }
                })));
            }
            for (var write : writes) {
                write.get(7, java.util.concurrent.TimeUnit.SECONDS);
            }
            assertTrue(finished.await(3, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            tasks.stop();
        }
    }

    /** 回滚不入队，提交后执行器拒绝时不在调用线程领取。 */
    @Test
    void rollbackAndRejectedSubmissionLeaveNoInlineClaim() {
        var tasks = new com.voice.user.manager.CommittedTasks();
        tasks.stop();
        when(outbox.insertPending(any())).thenAnswer(call -> {
            call.getArgument(0, BizOutboxDO.class).setId(42L);
            return 1;
        });
        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.enqueue("11", OutboxFrameType.USER_FOLLOWED, "{}");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        assertTrue(pending.isEmpty());
        ReflectionTestUtils.setField(publisher, "tasks", tasks);
        publisher.enqueue("11", OutboxFrameType.USER_FOLLOWED, "{}");
        verify(outbox, never()).claim(any(), any(), any(), any());
    }

    @Test
    void publishMarksSentAfterRedisOk() {
        BizOutboxDO row = row();
        assertEquals(1, delivery.publish(List.of(row)));
        verify(presence).publishPush("9|{\"type\":\"red_dot_changed\",\"eventId\":\"3\"}");
        verify(outbox).markSent(eq(List.of(3L)), any(), any());
    }

    @Test
    void redisFailureLeavesPending() {
        doThrow(new RuntimeException("redis")).when(presence).publishPush(any());
        assertEquals(0, delivery.publish(List.of(row())));
        verify(outbox).retry(eq(3L), any(), any(), eq(8), eq("RuntimeException"));
        verify(outbox, never()).markSent(any(), any(), any());
    }

    /** 损坏的 JSON 不得投递或标记成功，仍交给出站任务的重试流程。 */
    @Test
    void malformedFrameIsRetriedWithoutPublishing() {
        BizOutboxDO row = row();
        row.setPayload("{");
        assertEquals(0, delivery.publish(List.of(row)));
        verify(outbox).retry(eq(3L), any(), any(), eq(8), eq("IllegalStateException"));
        verify(presence, never()).publishPush(any());
        verify(outbox, never()).markSent(any(), any(), any());
    }

    /** 另一实例已领取时不能重复投递。 */
    @Test
    void skipsClaimedRow() {
        when(outbox.claim(any(), any(), any(), any())).thenReturn(0);
        assertEquals(0, delivery.publish(List.of(row())));
        verify(presence, never()).publishPush(any());
    }

    /** 模拟与即时推送交错领取，其中一条由另一实例持有，另有一条解析失败。 */
    @Test
    void partialClaimAndPartialDelivery() {
        var other = row();
        other.setId(4L);
        var broken = row();
        broken.setId(5L);
        broken.setPayload("{");
        when(outbox.listPending(anyInt(), any())).thenReturn(List.of(row(), other, broken));
        when(outbox.claim(any(), any(), any(), any())).thenReturn(2);
        when(outbox.owned(any(), any())).thenReturn(List.of(3L, 5L));
        assertEquals(1, publisher.flushPending());
        verify(outbox).claim(eq(List.of(3L, 4L, 5L)), any(), any(), any());
        verify(outbox).markSent(eq(List.of(3L)), any(), any());
        verify(outbox).retry(eq(5L), any(), any(), eq(8), any());
        verify(presence).publishPush(any());
    }

    /** 同组各自落库，提交后只领取和完成一次。 */
    @Test
    void groupsTwoMessagesWithoutRequery() {
        var sequence = new java.util.concurrent.atomic.AtomicLong();
        when(outbox.insertPending(any())).thenAnswer(call -> {
            call.getArgument(0, BizOutboxDO.class).setId(sequence.incrementAndGet());
            return 1;
        });
        when(outbox.claim(any(), any(), any(), any())).thenReturn(2);
        var frame = new com.voice.user.model.OutboxFrame(OutboxFrameType.USER_FOLLOWED, "{}");
        publisher.enqueueBatch("9", List.of(frame, frame));
        assertEquals(1, pending.size());
        pending.remove().run();
        verify(outbox).claim(eq(List.of(1L, 2L)), any(), any(), any());
        verify(outbox, never()).owned(any(), any());
        var order = org.mockito.Mockito.inOrder(presence);
        order.verify(presence).publishPush("9|{\"eventId\":\"1\"}");
        order.verify(presence).publishPush("9|{\"eventId\":\"2\"}");
        verify(outbox).markSent(eq(List.of(1L, 2L)), any(), any());
    }

    /** 真实执行动态 IN 和令牌条件，验证交错领取和旧令牌写回。 */
    @Test
    void batchSqlRespectsClaimOwnership() {
        try (var pool = new com.zaxxer.hikari.HikariDataSource()) {
            pool.setJdbcUrl("jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";MODE=MySQL");
            var sql = new org.springframework.jdbc.core.JdbcTemplate(pool);
            sql.execute("""
                    CREATE TABLE biz_outbox(id BIGINT PRIMARY KEY, status VARCHAR(20), claim_token VARCHAR(36),
                       locked_until TIMESTAMP, next_retry_time TIMESTAMP, published_at TIMESTAMP, last_error VARCHAR(50))
                    """);
            sql.execute("INSERT INTO biz_outbox(id,status) VALUES (1,'PENDING'), (2,'PENDING'), (3,'PENDING')");
            var configuration = new org.apache.ibatis.session.Configuration(new org.apache.ibatis.mapping.Environment(
                    "test", new org.mybatis.spring.transaction.SpringManagedTransactionFactory(), pool));
            configuration.addMapper(BizOutboxMapper.class);
            var factory = new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(configuration);
            var mapper = new org.mybatis.spring.SqlSessionTemplate(factory).getMapper(BizOutboxMapper.class);
            var now = java.time.LocalDateTime.of(2026, 12, 19, 12, 0);
            var ids = List.of(1L, 2L, 3L);
            assertEquals(1, mapper.claim(List.of(2L), "other", now, now.plusMinutes(2)));
            assertEquals(2, mapper.claim(ids, "original", now, now.plusMinutes(1)));
            assertEquals(List.of(1L, 3L), mapper.owned(ids, "original").stream().sorted().toList());
            assertEquals(2, mapper.claim(ids, "next", now.plusMinutes(1), now.plusMinutes(3)));
            assertEquals(0, mapper.markSent(ids, "original", now.plusMinutes(1)));
            assertEquals(2, mapper.markSent(ids, "next", now.plusMinutes(1)));
            assertEquals(List.of(2L), mapper.owned(ids, "other"));
        }
    }

    private static BizOutboxDO row() {
        BizOutboxDO row = new BizOutboxDO();
        row.setId(3L);
        row.setUserId("9");
        row.setPayload("{\"type\":\"red_dot_changed\"}");
        return row;
    }
}
