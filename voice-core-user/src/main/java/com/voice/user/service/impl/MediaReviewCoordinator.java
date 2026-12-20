package com.voice.user.service.impl;

import com.voice.common.text.AppClock;
import com.voice.common.transaction.AfterCommit;
import com.voice.user.dao.MediaReviewRecordMapper;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskExecutor;

import java.util.List;

/**
 * 提交后投递机审任务并限制本机并行数，定时补偿复用同一队列。
 *
 * @author scx
 */
@org.springframework.stereotype.Component
public class MediaReviewCoordinator {
    /** 领取并执行单条机审。 */
    @Resource
    private MachineReviewWorker machine;
    /** 失败只记录审核编号及异常类型。 */
    private static final Logger LOG = LoggerFactory.getLogger(MediaReviewCoordinator.class);

    /** 提交后只投递本机任务，待办记录由数据库保底。 */
    @Resource(name = "mediaReviewWorker")
    private TaskExecutor worker;
    /** 待执行和在途的任务共用容量，防止扫描时反复提交同一审核单。 */
    private final java.util.Set<Long> scheduled = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 跨即时与定时入口限制本机在途数量。 */
    private final java.util.concurrent.Semaphore capacity =
            new java.util.concurrent.Semaphore(com.voice.user.manager.BusinessWorkers.REVIEW_CAPACITY);

    /** 审核记录。 */
    @Resource
    private MediaReviewRecordMapper reviews;

    /** 先复制有效编号，避免提交前调用方修改原始列表。 */
    void submitAfterCommit(List<Long> reviewIds) {
        if (reviewIds == null || reviewIds.isEmpty()) {
            return;
        }
        List<Long> pending = reviewIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        // 待办已在业务事务落库。执行器不可用时交给调度器，不能影响已提交结果。
        AfterCommit.recoverable(() -> submit(pending),
                ex -> LOG.warn("机审投递等待补偿 type={}", ex.getClass().getSimpleName()));
    }

    /** 只投递到期记录，最终执行权由数据库领取结果决定。 */
    void retryDue() {
        int limit = Math.min(50, capacity.availablePermits());
        if (limit > 0) {
            submit(reviews.due(AppClock.now(), limit));
        }
    }

    /** 队列已满时停止本批，剩余记录仍可重新领取。 */
    private void submit(List<Long> reviewIds) {
        for (Long id : reviewIds) {
            if (!scheduled.add(id)) {
                continue;
            }
            if (!capacity.tryAcquire()) {
                scheduled.remove(id);
                return;
            }
            try {
                worker.execute(() -> runScheduled(id));
            } catch (java.util.concurrent.RejectedExecutionException ex) {
                release(id);
                LOG.warn("机审队列已满，等待定时领取 reviewId={}", id);
                return;
            }
        }
    }

    /** 即使数据库领取失败或令牌过期，也允许后续扫描重新唤醒。 */
    private void runScheduled(long id) {
        try {
            machine.reviewOne(id);
        } finally {
            release(id);
        }
    }

    /** 释放本机占位，不改变数据库领取归属。 */
    private void release(long id) {
        scheduled.remove(id);
        capacity.release();
    }
}
