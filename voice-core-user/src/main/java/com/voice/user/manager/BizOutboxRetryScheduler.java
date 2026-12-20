package com.voice.user.manager;

import com.voice.user.service.BizOutboxPublisher;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import java.time.Duration;

/**
 * 仅由 WebSocket 入口显式导入，避免 App 扫描共享 Core 时重复启动出站任务。
 *
 * @author scx
 */
public class BizOutboxRetryScheduler {
    /** 日志。 */
    private static final Logger LOG = LoggerFactory.getLogger(BizOutboxRetryScheduler.class);

    /** 负责领取和发布到期的出站帧。 */
    @Resource
    private BizOutboxPublisher publisher;

    /**
     * 每轮结束后等待 15 秒。多个 WebSocket 实例按领取编号竞争到期任务。
     */
    @Resource
    private FixedDelayJobs jobs;
    /** 长批次工作使用单独执行器，不能拖住其他扫描。 */
    @Resource(name = "outboxRetryWorker")
    private org.springframework.core.task.TaskExecutor worker;


    /** 服务就绪后注册一次。 */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        jobs.repeat("outbox", Duration.ofSeconds(15), worker, this::flush);
    }

    /** 处理一轮到期任务。 */
    public void flush() {
        try {
            int sent = publisher.flushPending();
            // 没有补发成功的行时不打成功日志，避免定时任务刷屏。
            if (sent > 0) {
                LOG.info("outbox flushed {}", sent);
            }
        } catch (RuntimeException ex) {
            // 单轮查询异常不能中断后续扫描，已领取的任务可在租期结束后重新领取。
            LOG.warn("outbox flush failed", ex);
        }
    }
}
