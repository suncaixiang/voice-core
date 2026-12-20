package com.voice.user.manager;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 用受控时钟和手动队列验证长批次不重叠、异常和拒绝后仍安排下一轮。
 *
 * @author scx
 */
class FixedDelayJobsTest {
    /** 工作入队时没有下一次计时，处理完毕后才从当前时刻开始计算。 */
    @Test
    void waitsForCompletionAndRecoversFromRejection() {
        var timer = mock(TaskScheduler.class);
        var jobs = new FixedDelayJobs();
        ReflectionTestUtils.setField(jobs, "taskScheduler", timer);
        when(timer.getClock()).thenReturn(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        var queue = new ArrayDeque<Runnable>();
        try {
            jobs.repeat("batch", Duration.ofSeconds(3), queue::add, () -> {
                throw new IllegalStateException("failed");
            });
            verifyNoInteractions(timer);
            queue.removeFirst().run();
            var trigger = ArgumentCaptor.forClass(Runnable.class);
            verify(timer).schedule(trigger.capture(), eq(Instant.ofEpochSecond(3)));
            trigger.getValue().run();
            assertEquals(1, queue.size());
            jobs.repeat("other", Duration.ofSeconds(15), command -> {
                throw new RejectedExecutionException("full");
            }, queue::clear);
            verify(timer).schedule(trigger.capture(), eq(Instant.ofEpochSecond(15)));
            assertEquals(1, queue.size());
        } finally {
            jobs.shutdown();
        }
    }
}
