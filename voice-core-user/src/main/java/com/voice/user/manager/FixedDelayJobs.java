package com.voice.user.manager;

import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.Duration;
import java.util.concurrent.RejectedExecutionException;

/**
 * 只由启用调度的服务导入。计时线程只投递，工作结束后再开始计算下次间隔。
 *
 * @author scx
 */
public class FixedDelayJobs {
    /** 只记录任务名和异常类型。 */
    private static final Logger LOG = LoggerFactory.getLogger(FixedDelayJobs.class);
    /** Spring 负责定时器的启动和关闭。 */
    @Resource
    private TaskScheduler taskScheduler;
    /** 短扫描共享工作线程，长任务通过各自的专用队列执行。 */
    private final ThreadPoolTaskExecutor scans = CommittedTasks.pool("job-scan", 2, 16);
    /** 停机后不再登记新触发。 */
    private final java.util.concurrent.atomic.AtomicBoolean stopped = new java.util.concurrent.atomic.AtomicBoolean();

    /** 同一任务只有前一轮结束后才会再次入队。 */
    public void repeat(String name, Duration delay, Runnable work) {
        repeat(name, delay, scans, work);
    }

    /** 使用任务所属的工作池。首次执行也不在启动线程内访问外部服务。 */
    public void repeat(String name, Duration delay, org.springframework.core.task.TaskExecutor executor, Runnable work) {
        if (stopped.get()) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    work.run();
                } catch (RuntimeException ex) {
                    LOG.warn("定时任务执行失败 name={} type={}", name, ex.getClass().getSimpleName());
                } finally {
                    next(name, delay, executor, work);
                }
            });
        } catch (RejectedExecutionException ex) {
            LOG.warn("定时任务队列繁忙，等待下一轮 name={}", name);
            next(name, delay, executor, work);
        }
    }

    /** 拒绝和完成共用同一条定时链，不积压过期触发。 */
    private void next(String name, Duration delay, org.springframework.core.task.TaskExecutor executor, Runnable work) {
        if (!stopped.get()) {
            taskScheduler.schedule(() -> repeat(name, delay, executor, work), taskScheduler.getClock().instant().plus(delay));
        }
    }

    /** 停止投递，未处理的持久化任务由其他实例或下次启动恢复。 */
    @PreDestroy
    void shutdown() {
        stopped.set(true);
        scans.shutdown();
    }
}
