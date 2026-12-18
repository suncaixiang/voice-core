package com.voice.user.manager;

import com.voice.infrastructure.redis.RedisBatch;
import com.voice.user.service.UserRelationService;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import org.redisson.api.RedissonClient;

/**
 * 分批校准关注统计。每次只扫一小批，禁止一次加载全表。
 *
 * @author scx
 */
@Component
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
    @Scheduled(fixedDelayString = "PT10M")
    public void recalculateBatch() {
        try {
            RedisBatch.scan(redis, jobPrefix + ":relation:recalc", cursor -> relations.recalculateBatch(cursor, BATCH));
        } catch (RuntimeException ex) {
            LOG.warn("关系校准失败，保留本批进度", ex);
        }
    }
}
