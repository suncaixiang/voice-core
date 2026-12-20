package com.voice.user.manager;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 业务执行器按等待的外部资源隔离。线程只在实际提交时创建。
 *
 * @author scx
 */
@Configuration(proxyBeanMethods = false)
public class BusinessWorkers {
    /** 单实例并发调用机审服务的最大数量。 */
    private static final int REVIEW_THREADS = 4;
    /** 机审队列和执行中任务的总容量。 */
    public static final int REVIEW_CAPACITY = REVIEW_THREADS + 16;

    /** 机审超时不影响房间通知。 */
    @Bean
    public ThreadPoolTaskExecutor mediaReviewWorker() {
        return bounded("media-review", REVIEW_THREADS, REVIEW_CAPACITY - REVIEW_THREADS);
    }

    /** 房间通知和移除成员后的任务收尾。 */
    @Bean
    public ThreadPoolTaskExecutor roomEventWorker() {
        return bounded("room-event", 2, 64);
    }

    /** 只组装执行器，初始化与停止由 Spring 管理。 */
    public static ThreadPoolTaskExecutor bounded(String name, int threads, int capacity) {
        ThreadPoolTaskExecutor worker = new ThreadPoolTaskExecutor();
        worker.setCorePoolSize(threads);
        worker.setMaxPoolSize(threads);
        worker.setQueueCapacity(capacity);
        worker.setThreadNamePrefix(name + "-");
        return worker;
    }
}
