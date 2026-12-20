package com.voice.room.service.impl;

import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.infrastructure.config.RedisConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * 真实 Redis 配合本机模拟 HTTP，验证连续取批、租约互斥和自然过期。
 *
 * @author scx
 */
@EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
class RoomRtcQueueTest {
    /** 只连接本地测试实例的独立逻辑库。 */
    @Test
    void drainsMultipleBatchesWithoutSendingExpiredOrClaimedTasks() {
        var config = new RedisProperties();
        config.setHost("127.0.0.1");
        config.setPort(Integer.parseInt(System.getProperty("voice.test.redis.port")));
        config.setDatabase(8);
        var redis = new RedisConfig().redissonClient(config);
        String key = RoomRedisKeys.BASE + "heartbeat:revoke";
        var queue = redis.<String>getScoredSortedSet(key);
        long now = new RoomSnapshots(redis).now();
        String held = "revoke:0000001:650:" + now;
        String expired = "revoke:0000001:651:" + (now - 400000);
        var mine = new java.util.ArrayList<String>();
        try {
            assertTrue(queue.isEmpty());
            var rtc = new RoomRtcRevoker();
            var settings = new RoomRtcConfig();
            ReflectionTestUtils.setField(rtc, "config", settings);
            ReflectionTestUtils.setField(rtc, "redis", redis);
            var builder = RestClient.builder();
            var server = MockRestServiceServer.bindTo(builder).build();
            ReflectionTestUtils.setField(rtc, "client", builder.build());
            settings.appId = "test";
            settings.customer = "local";
            settings.secret = "test";
            server.expect(ExpectedCount.times(500), requestTo("https://api.agora.io/dev/v1/kicking-rule"))
                    .andRespond(withSuccess("{\"status\":\"success\"}", MediaType.APPLICATION_JSON));
            for (int id = 1; id <= 500; id++) {
                String task = "revoke:0000001:" + id + ":" + now;
                mine.add(task);
                queue.add(now, task);
            }
            mine.add(expired);
            mine.add(held);
            queue.add(now, expired);
            queue.add(now + 60000, held);
            rtc.revokeExpired();
            server.verify();
            assertEquals(1, queue.size());
            assertTrue(queue.contains(held));
            assertEquals(1L, ((java.util.concurrent.atomic.LongAdder)
                    ReflectionTestUtils.getField(rtc, "expired")).sum());
        } finally {
            if (!mine.isEmpty()) {
                queue.removeAll(mine);
            }
            redis.shutdown();
        }
    }

    /** 两条即时撤权线程争同一任务时只发送一次，普通任务没有许可时不应占租约。 */
    @Test
    void competesForOneTaskAndReservesImmediateQuota() throws Exception {
        var config = new RedisProperties();
        config.setHost("127.0.0.1");
        config.setPort(Integer.parseInt(System.getProperty("voice.test.redis.port")));
        config.setDatabase(8);
        var redis = new RedisConfig().redissonClient(config);
        var queue = redis.<String>getScoredSortedSet(RoomRedisKeys.BASE + "heartbeat:revoke");
        long now = new RoomSnapshots(redis).now();
        String shared = "revoke:0000001:660:" + now;
        String normal = "revoke:0000001:661:" + now;
        String immediate = "revoke:0000001:662:" + now;
        String app = java.util.UUID.randomUUID().toString();
        String limit = RoomRedisKeys.BASE + "rtc:limit:" + app;
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            assertTrue(queue.isEmpty());
            var rtc = new RoomRtcRevoker();
            var settings = new RoomRtcConfig();
            ReflectionTestUtils.setField(rtc, "config", settings);
            var builder = RestClient.builder();
            var server = MockRestServiceServer.bindTo(builder).build();
            ReflectionTestUtils.setField(rtc, "redis", redis);
            ReflectionTestUtils.setField(rtc, "client", builder.build());
            settings.appId = app;
            settings.customer = "local";
            settings.secret = "test";
            String url = "https://api.agora.io/dev/v1/kicking-rule";
            server.expect(requestTo(url)).andRespond(withSuccess("{\"status\":\"success\"}", MediaType.APPLICATION_JSON));
            server.expect(requestTo(url)).andRespond(withSuccess("{\"status\":\"success\"}", MediaType.APPLICATION_JSON));
            server.expect(requestTo(url)).andRespond(org.springframework.test.web.client.response.MockRestResponseCreators
                    .withStatus(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS));
            queue.add(now, shared);
            var ready = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.Callable<Void> revoke = () -> {
                ready.await(5, java.util.concurrent.TimeUnit.SECONDS);
                rtc.revoke(shared);
                return null;
            };
            var first = workers.submit(revoke);
            var second = workers.submit(revoke);
            first.get(5, java.util.concurrent.TimeUnit.SECONDS);
            second.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue(queue.isEmpty());
            ReflectionTestUtils.setField(rtc, "revokeQps", 2);
            var regular = redis.getRateLimiter(limit + ":regular");
            regular.trySetRate(org.redisson.api.RateType.OVERALL, 1, java.time.Duration.ofSeconds(5));
            assertTrue(regular.tryAcquire());
            queue.add(now, normal);
            rtc.revokeExpired();
            assertEquals((double) now, queue.getScore(normal));
            queue.add(now, immediate);
            rtc.revoke(immediate);
            // 供应商限流时保持租约，立即重试不能再次请求，停机也不再领取新任务。
            ReflectionTestUtils.setField(rtc, "revokeQps", 0);
            rtc.revoke(normal);
            assertTrue(queue.getScore(normal) > now);
            rtc.revoke(normal);
            queue.add(now, normal);
            rtc.stop();
            rtc.revokeExpired();
            assertEquals((double) now, queue.getScore(normal));
            server.verify();
            assertEquals(1, queue.size());
            assertTrue(queue.contains(normal));
        } finally {
            queue.removeAll(java.util.List.of(shared, normal, immediate));
            redis.getRateLimiter(limit + ":regular").delete();
            redis.getRateLimiter(limit + ":immediate").delete();
            redis.shutdown();
        }
    }
}
