package com.voice.user.im.service.impl;

import com.voice.infrastructure.agora.AgoraChatClient;
import com.voice.user.dao.UserBlacklistMapper;
import com.voice.user.enums.UserBlacklistAction;
import com.voice.user.im.dao.ImBlacklistTaskMapper;
import com.voice.user.im.model.ImBlacklistTask;
import com.voice.user.manager.CommittedTasks;
import com.voice.user.model.UserBlacklistChangedEvent;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 个人方向独立变化、声网双向拦截以及部分成功后的补偿。
 *
 * @author scx
 */
class ImBlacklistSyncTest {
    /** 排序较小的一方。 */
    private static final String LOW = "10000001";
    /** 排序较大的一方。 */
    private static final String HIGH = "10000002";
    /** 业务名单。 */
    private final UserBlacklistMapper blocks = mock(UserBlacklistMapper.class);
    /** 持久化任务。 */
    private final ImBlacklistTaskMapper tasks = mock(ImBlacklistTaskMapper.class);
    /** 外部服务。 */
    private final AgoraChatClient chat = mock(AgoraChatClient.class);
    /** 同步入口。 */
    private final ImBlacklistSync sync = new ImBlacklistSync();

    /** 不连接外部账号，使用真实配对及加锁逻辑。 */
    @BeforeEach
    void setup() {
        var redis = mock(RedissonClient.class);
        var lock = mock(RLock.class);
        when(redis.getLock(anyString())).thenReturn(lock);
        when(lock.tryLock()).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
        ReflectionTestUtils.setField(sync, "redis", redis);
        ReflectionTestUtils.setField(sync, "worker", mock(CommittedTasks.class));
        ReflectionTestUtils.setField(sync, "chat", chat);
        ReflectionTestUtils.setField(sync, "blocks", blocks);
        ReflectionTestUtils.setField(sync, "tasks", tasks);
    }

    /** 互拉不重复同步。单侧未注册不能主动补注册或持续重试。 */
    @Test
    void skipsRedundantAndUnregisteredPairs() {
        sync.changed(new UserBlacklistChangedEvent(HIGH, LOW, UserBlacklistAction.ADD, false));
        verifyNoInteractions(tasks);
        when(tasks.registered(LOW, HIGH)).thenReturn(List.of(LOW));
        sync.changed(new UserBlacklistChangedEvent(HIGH, LOW, UserBlacklistAction.ADD, true));
        verify(tasks, never()).replace(any(), any(), any());
        when(tasks.registered(LOW, HIGH)).thenReturn(List.of(LOW, HIGH));
        sync.changed(new UserBlacklistChangedEvent(HIGH, LOW, UserBlacklistAction.ADD, true));
        verify(tasks).replace(eq(LOW), eq(HIGH), any());
        verifyNoInteractions(chat);
    }

    /** 第二侧失败后先保留任务。旧任务再执行应按最后解除后的状态同步两边。 */
    @Test
    void retriesAgainstLatestState() {
        when(tasks.current(LOW, HIGH)).thenReturn(new ImBlacklistTask(1, LOW, HIGH, null, null, null),
                new ImBlacklistTask(2, LOW, HIGH, null, null, null));
        when(blocks.restricted(LOW, HIGH)).thenReturn(true, false);
        doThrow(new IllegalStateException()).when(chat).block("u" + HIGH, "u" + LOW);
        sync.sync(LOW, HIGH);
        verify(chat).block("u" + LOW, "u" + HIGH);
        verify(tasks).delay(eq(1L), any());
        verify(tasks, never()).complete(1L);
        sync.sync(LOW, HIGH);
        verify(chat).unblock("u" + LOW, "u" + HIGH);
        verify(chat).unblock("u" + HIGH, "u" + LOW);
        verify(tasks).complete(2L);
    }
}
