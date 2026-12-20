package com.voice.room.service.impl;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voice.infrastructure.redis.RedisScripts;
import com.voice.infrastructure.redis.RoomRedisKeys;
import jakarta.annotation.Resource;
import org.redisson.api.RRateLimiter;
import org.redisson.api.RateType;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/**
 * 负责即时与定时撤权，共用同一队列、领取脚本和声网请求预算。
 *
 * @author scx
 */
@Component
class RoomRtcRevoker {
    /** 撤权所需的声网配置。 */
    @Resource
    private RoomRtcConfig config;
    /** 声网撤权失败日志。 */
    private static final Logger LOG = LoggerFactory.getLogger(RoomRtcRevoker.class);

    /** 共享声网应用的每秒请求预算。未配置时沿用单工作线程，不假设供应商额度。 */
    @Value("${voice.agora.rtc.revoke-qps:0}")
    private int revokeQps;

    /** 本机发送成功次数。 */
    private final LongAdder succeeded = new LongAdder();

    /** 自然过期不算撤权成功。 */
    private final LongAdder expired = new LongAdder();

    /** 远端异常或拒绝，任务留待重试。 */
    private final LongAdder failures = new LongAdder();

    /** 请求超时，结果不确定时保留原任务。 */
    private final LongAdder timeouts = new LongAdder();

    /** 对方明确拒绝请求或返回失败。 */
    private final LongAdder rejected = new LongAdder();

    /** 达到共享速率上限或收到 HTTP 429 的次数。 */
    private final LongAdder limited = new LongAdder();

    /** 容器关闭后停止领取新任务，让已领取的调用按原超时结束。 */
    private final AtomicBoolean stopping = new AtomicBoolean();

    /** 延迟重试撤权的有序集合。 */
    private static final String QUEUE = RoomRedisKeys.BASE + "heartbeat:revoke";

    /** 多实例按任务抢占十秒处理时间。 */
    private static final String CLAIM = RedisScripts.load("room/rtc-claim.lua");

    /** 复用有超时限制的频道管理客户端。 */
    private final RestClient client = createClient();

    /** 撤权队列连接。 */
    @Resource
    private RedissonClient redis;

    /** 单个请求超时须短于队列任务的占用时间。 */
    private static RestClient createClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(2000);
        return RestClient.builder().requestFactory(factory).build();
    }

    /** 有积压时连续取批，单轮限时，退避、空队列和连续抢空都交回调度器。 */
    void revokeExpired() {
        long start = System.nanoTime();
        var clock = new RoomSnapshots(redis);
        while (!stopping.get() && System.nanoTime() - start < Duration.ofSeconds(10).toNanos()) {
            Collection<String> tasks = redis.<String>getScoredSortedSet(QUEUE)
                    .valueRange(0, true, clock.now(), true, 0, 20);
            if (tasks.isEmpty() || !drain(tasks, start)) {
                return;
            }
        }
    }

    /** 只有线程即将调用远端时才领取一条，失败停止本轮，避免对故障服务持续加压。 */
    private boolean drain(Collection<String> tasks, long start) {
        boolean progress = false;
        var budget = regularBudget();
        for (String task : tasks) {
            if (stopping.get() || System.nanoTime() - start >= Duration.ofSeconds(10).toNanos()) {
                break;
            }
            var result = process(task, budget);
            if (result == Outcome.BACKOFF) {
                return false;
            }
            progress |= result == Outcome.DONE;
        }
        return progress;
    }

    /** 拉黑优先使用独立的一份额度。只有一份总额度时两路竞争同一许可。 */
    void revoke(String task) {
        process(task, revokeQps > 1 ? budget("immediate", 1) : regularBudget());
    }

    /** 普通通道为即时操作留出每秒一次请求。 */
    private RRateLimiter regularBudget() {
        return revokeQps > 0 ? budget("regular", Math.max(1, revokeQps - 1)) : null;
    }

    /** 同一声网应用的所有实例共享限额，不在业务线程重置正在消耗的许可。 */
    private RRateLimiter budget(String channel, int rate) {
        var limiter = redis.getRateLimiter(RoomRedisKeys.BASE + "rtc:limit:" + config.appId + ":" + channel);
        limiter.trySetRate(RateType.OVERALL, rate, Duration.ofSeconds(1), Duration.ofMinutes(1));
        return limiter;
    }

    /**
     * 区分抢占失败、处理完成和需要退避。
     *
     * @author scx
     */
    private enum Outcome {
        /** 其他实例已经处理或领取。 */
        SKIPPED,
        /** 已成功撤权或凭证自然过期。 */
        DONE,
        /** 额度已满或调用异常。 */
        BACKOFF
    }

    /** 限流时不持有任务租约。自然失效和领取都由 Redis 按同一个服务端时钟判断。 */
    private Outcome process(String task, RRateLimiter budget) {
        if (budget != null && !budget.tryAcquire()) {
            limited.increment();
            return Outcome.BACKOFF;
        }
        long result = RedisScripts.number(redis, CLAIM, List.of(QUEUE), task, Long.toString((config.ttlSeconds + 60L) * 1000));
        if (result < 0) {
            expired.increment();
            return Outcome.DONE;
        }
        if (result == 0) {
            return Outcome.SKIPPED;
        }
        return sendClaimed(task);
    }

    /** 按旧会话请求远端，失败时不覆盖其他节点的后续领取时间。 */
    private Outcome sendClaimed(String task) {
        try {
            if (request(task)) {
                redis.getScoredSortedSet(QUEUE).remove(task);
                succeeded.increment();
                return Outcome.DONE;
            }
            rejected.increment();
        } catch (org.springframework.web.client.RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 429) {
                limited.increment();
            } else {
                rejected.increment();
            }
        } catch (RuntimeException ex) {
            if (ex.getCause() instanceof java.net.SocketTimeoutException) {
                timeouts.increment();
            }
            LOG.warn("声网撤权异常 type={}", ex.getClass().getSimpleName());
        }
        failures.increment();
        LOG.warn("声网撤权暂缓 success={} expired={} failed={} limited={} rejected={} timeouts={}",
                succeeded.sum(), expired.sum(), failures.sum(), limited.sum(), rejected.sum(), timeouts.sum());
        return Outcome.BACKOFF;
    }

    /** 请求使用任务记录中的原频道和旧 UID，不读取用户当前所在房间。 */
    private boolean request(String task) {
        String[] fields = task.split(":");
        ObjectNode response = client.post()
                .uri("https://api.agora.io/dev/v1/kicking-rule")
                .headers(headers -> headers.setBasicAuth(config.customer, config.secret))
                .body(Map.of("appid", config.appId, "cname", "r" + fields[1], "uid", Long.valueOf(fields[2]),
                        "time", config.ttlSeconds / 60 + 1, "privileges", List.of("join_channel")))
                .retrieve().body(ObjectNode.class);
        return response != null && "success".equals(response.path("status").asText());
    }

    /** 停止连续取批，尚未领取的工作由其余实例接手。 */
    @jakarta.annotation.PreDestroy
    void stop() {
        stopping.set(true);
    }
}
