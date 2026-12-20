package com.voice.user.manager;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import java.util.stream.IntStream;

/**
 * 已持久化待办的即时唤醒。提交线程只入队，拒绝或停机时由原有扫描任务接手。
 *
 * @author scx
 */
@Component
public class CommittedTasks {
    /** 只记录任务类型，避免输出推送内容。 */
    private static final Logger LOG = LoggerFactory.getLogger(CommittedTasks.class);
    /** 同一用户的即时推送进入同一条先进先出队列。 */
    private final List<ThreadPoolTaskExecutor> outbox = IntStream.range(0, 4)
            .mapToObj(index -> pool("outbox-" + index, 1, 256)).toList();
    /** 外部注册耗时不能拖住推送和解散。 */
    private final ThreadPoolTaskExecutor registrations = pool("im-register", 2, 256);
    /** 解散后只负责回收已经隔离的成员。 */
    private final ThreadPoolTaskExecutor closures = pool("room-close", 2, 256);

    /** 使用拒绝策略明确的有界队列，绝不在提交线程回退执行。 */
    static ThreadPoolTaskExecutor pool(String name, int threads, int capacity) {
        ThreadPoolTaskExecutor executor = BusinessWorkers.bounded(name, threads, capacity);
        executor.initialize();
        return executor;
    }

    /** 同一账号即时任务按入队顺序领取。 */
    public void publish(String userId, Runnable task) {
        submit(outbox.get(Math.floorMod(userId.hashCode(), outbox.size())), "outbox", task);
    }

    /** 远程 IM 注册由独立线程处理。 */
    public boolean register(Runnable task) {
        return submit(registrations, "im", task);
    }

    /** 单轮补偿只占用部分队列，预留一半容量给即时注册。 */
    public int registrationCapacity() {
        return Math.max(0, registrations.getQueueCapacity() / 2 - registrations.getQueueSize());
    }

    /** 关闭准入后再投递分批清理。 */
    public void closeRoom(Runnable task) {
        submit(closures, "room", task);
    }

    /** 拒绝和处理失败都保留原待办，不能让已提交的业务返回失败。 */
    private static boolean submit(ThreadPoolTaskExecutor executor, String type, Runnable task) {
        try {
            executor.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException ex) {
                    LOG.warn("待办执行失败，等待补偿 type={} cause={}", type, ex.getClass().getSimpleName());
                }
            });
            return true;
        } catch (java.util.concurrent.RejectedExecutionException ex) {
            LOG.warn("待办队列已满或关闭，等待补偿 type={}", type);
            return false;
        }
    }

    /** 服务关闭时未启动的任务留给持久化扫描。 */
    @PreDestroy
    public void stop() {
        outbox.forEach(ThreadPoolTaskExecutor::shutdown);
        registrations.shutdown();
        closures.shutdown();
    }
}
