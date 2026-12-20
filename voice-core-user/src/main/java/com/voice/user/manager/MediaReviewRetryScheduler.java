package com.voice.user.manager;

import com.voice.user.service.MediaReviewService;
import jakarta.annotation.Resource;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import java.time.Duration;

/**
 * 由 App 入口显式导入。共享 Core 时不让其他服务重复开启机审调度。
 *
 * @author scx
 */
public class MediaReviewRetryScheduler {
    /** 机审投递入口。 */
    @Resource
    private MediaReviewService reviews;

    /** 到期扫描覆盖提交后宕机和执行器拒绝任务的情况。 */
    @Resource
    private FixedDelayJobs jobs;

    /** 服务就绪后注册一次。 */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        jobs.repeat("media-review", Duration.ofSeconds(15), this::retry);
    }

    /** 处理一轮到期任务。 */
    public void retry() {
        reviews.retryDue();
    }
}
