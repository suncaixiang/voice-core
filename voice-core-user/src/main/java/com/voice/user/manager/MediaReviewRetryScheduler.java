package com.voice.user.manager;

import com.voice.user.service.MediaReviewService;
import jakarta.annotation.Resource;
import org.springframework.scheduling.annotation.Scheduled;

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
    @Scheduled(fixedDelayString = "PT15S")
    public void retry() {
        reviews.retryDue();
    }
}
