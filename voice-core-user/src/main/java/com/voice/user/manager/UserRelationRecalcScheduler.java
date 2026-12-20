package com.voice.user.manager;

import com.voice.infrastructure.redis.RedisBatch;
import com.voice.user.service.UserRelationService;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import java.time.Duration;

import org.redisson.api.RedissonClient;

/**
 * 分批校准关注统计。每次只扫一小批，禁止一次加载全表。
 *
 * @author scx
 */
public class UserRelationRecalcScheduler {
    /** 同环境实例共享进度，不同环境独立扫描。 */
    @org.springframework.beans.factory.annotation.Value("${voice.jobs.prefix:voice}")
    private String jobPrefix;
    /** 日志。 */
    private static final Logger LOG = LoggerFactory.getLogger(UserRelationRecalcScheduler.class);
    /** 每批条数。 */
    private static final int BATCH = 100;
    /** 上一批最后一个账号主键。从头扫时为 0。 */
    @Resource
    private RedissonClient redis;

    /** 校准。 */
    @Resource
    private UserRelationService relations;

    /**
     * 每隔一段时间校准一批。扫完再从头。
     */
    @Resource
    private FixedDelayJobs jobs;
    /** 长批次工作使用单独执行器，不能拖住其他扫描。 */
    @Resource(name = "relationWorker")
    private org.springframework.core.task.TaskExecutor worker;


    /** 服务就绪后注册一次。 */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        jobs.repeat("relations", Duration.ofMinutes(10), worker, this::recalculateBatch);
    }

    /** 处理一轮到期任务。 */
    public void recalculateBatch() {
        try {
            RedisBatch.scan(redis, jobPrefix + ":relation:recalc", cursor -> relations.recalculateBatch(cursor, BATCH));
        } catch (RuntimeException ex) {
            LOG.warn("关系校准失败，保留本批进度", ex);
        }
    }
}
