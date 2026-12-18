package com.voice.room.service.impl;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.agora.token.ChatTokenPacker;
import com.voice.infrastructure.redis.RedisScripts;
import com.voice.room.model.RoomSessionView;
import jakarta.annotation.Resource;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import java.security.SecureRandom;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 按房间号签发听众凭证，按旧会话的独立 UID 撤权。
 *
 * @author scx
 */
@Component
class RoomRtc {
    /** 声网撤权失败日志。 */
    private static final Logger LOG = LoggerFactory.getLogger(RoomRtc.class);
    /** 听众凭证有效秒数。 */
    @Value("${voice.agora.rtc.ttl-seconds:300}")
    private int ttlSeconds = 300;
    /** 延迟重试撤权的有序集合。 */
    private static final String QUEUE = RoomMemberStore.BASE + "heartbeat:revoke";
    /** 多实例按任务抢占十秒处理时间。 */
    private static final String CLAIM = RedisScripts.load("room/rtc-claim.lua");
    /** 复用有超时限制的频道管理客户端。 */
    private final RestClient client = createClient();
    /** 分配临时声网编号。 */
    private final SecureRandom random = new SecureRandom();
    /** 撤权队列连接。 */
    @Resource
    private RedissonClient redis;
    /** 声网应用编号。 */
    @Value("${voice.agora.rtc.app-id:}")
    private String appId;
    /** 声网签名证书。 */
    @Value("${voice.agora.rtc.app-certificate:}")
    private String certificate;
    /** 频道管理客户编号。 */
    @Value("${voice.agora.rtc.customer-id:}")
    private String customer;
    /** 频道管理密钥。 */
    @Value("${voice.agora.rtc.customer-secret:}")
    private String secret;

    /** 缺少配置时在切房之前失败。 */
    void requireConfigured() {
        if (!appId.matches("[a-fA-F0-9]{32}") || !certificate.matches("[a-fA-F0-9]{32}")
                || customer.isBlank() || secret.isBlank()) {
            throw new BizException(ErrorCode.BUSY, "声网 RTC 未配置");
        }
    }

    /** 每个新会话使用独立的非零声网编号。 */
    String uid() {
        // 每次新进房单独分配声网编号，降低旧撤权任务影响新连接的风险。
        return Integer.toString(random.nextInt(1, Integer.MAX_VALUE));
    }

    /** 只有进房和续签响应携带声网凭证。 */
    RoomSessionView issue(RoomSessionView session) {
        // 频道名保留房间号前导零，撤权时必须使用相同的命名规则。
        String channel = "r" + session.roomNo();
        String token = ChatTokenPacker.audience(appId, certificate, channel, Integer.toString(session.rtcUid()), ttlSeconds);
        return new RoomSessionView(session.roomNo(), session.sessionId(), session.roomRole(), session.confirmed(),
                session.onlineCount(), session.version(), session.rtcUid(), appId, channel, token, ttlSeconds);
    }

    /** 单个请求超时须短于队列任务的占用时间。 */
    private static RestClient createClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(2000);
        return RestClient.builder().requestFactory(factory).build();
    }

    /** 只撤销旧会话的 UID，不影响同一用户再次进房。 */
    void revokeExpired() {
        long now = System.currentTimeMillis();
        // 只取已到重试时间的任务，每批最多处理 20 条。
        Collection<String> tasks = redis.<String>getScoredSortedSet(QUEUE).valueRange(0, true, now, true, 0, 20);
        if (tasks == null || tasks.isEmpty()) {
            return;
        }
        for (String task : tasks) {
            try {
                revoke(task);
            } catch (RuntimeException ex) {
                LOG.warn("声网撤权失败，稍后重试，异常类型 {}", ex.getClass().getSimpleName());
            }
        }
    }

    /** 按任务领取时刻计算重试时间，已自然过期的凭证无需再次撤销。 */
    private void revoke(String task) {
        long now = System.currentTimeMillis();
        // 队列成员依次为撤权标记、房间号、旧声网编号和离房毫秒时间戳。
        String[] fields = task.split(":");
        if (Long.parseLong(fields[3]) + (ttlSeconds + 60L) * 1000 < now) {
            redis.getScoredSortedSet(QUEUE).remove(task);
            return;
        }
        // 多实例可能读到同一任务，只有原子领取成功的实例才调用声网。
        if (!Long.valueOf(1).equals(RedisScripts.number(redis, CLAIM, List.of(QUEUE), task, Long.toString(now)))) {
            return;
        }
        ObjectNode response = client.post()
                .uri("https://api.agora.io/dev/v1/kicking-rule")
                .headers(headers -> headers.setBasicAuth(customer, secret))
                .body(Map.of("appid", appId, "cname", "r" + fields[1], "uid", Long.valueOf(fields[2]),
                        "time", ttlSeconds / 60 + 1, "privileges", List.of("join_channel")))
                .retrieve().body(ObjectNode.class);
        // 声网明确返回成功才移除任务，其他结果保留到下轮重试。
        if (response != null && "success".equals(response.path("status").asText())) {
            redis.getScoredSortedSet(QUEUE).remove(task);
        } else {
            LOG.warn("声网拒绝撤权，房间号 {}", fields[1]);
        }
    }
}
