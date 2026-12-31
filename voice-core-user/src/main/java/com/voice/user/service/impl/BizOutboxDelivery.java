package com.voice.user.service.impl;

import com.voice.user.enums.OutboxFrameType;
import com.voice.user.service.UserBlacklistService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voice.common.text.AppClock;
import com.voice.common.text.JsonUtils;
import com.voice.user.dao.BizOutboxMapper;
import com.voice.user.dataobject.BizOutboxDO;
import com.voice.user.model.PresencePushNotice;
import com.voice.user.service.UserPresenceService;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 按领取令牌投递同一接收人的消息，分别确认成功和失败的记录。
 *
 * @author scx
 */
@Component
class BizOutboxDelivery {
    /** 个人拉黑与双向互动权限。 */
    @jakarta.annotation.Resource
    private UserBlacklistService blacklist;

    /** 日志。 */
    private static final Logger LOG = LoggerFactory.getLogger(BizOutboxDelivery.class);

    /** 连续失败上限。 */
    @org.springframework.beans.factory.annotation.Value("${voice.outbox.max-attempts:8}")
    private int maxAttempts = 8;

    /** 使用同一 JSON 协议写入事件编号，禁止重复字段。 */
    @Resource
    private ObjectMapper json;

    /** Outbox 行。 */
    @Resource
    private BizOutboxMapper outbox;

    /** 推送频道。 */
    @Resource
    private UserPresenceService presence;

    /** 工作线程启动后才领取，持有数据库连接期间不发布 Redis 消息。 */
    int publish(List<BizOutboxDO> rows) {
        List<Long> ids = rows.stream().map(BizOutboxDO::getId).toList();
        String token = java.util.UUID.randomUUID().toString();
        try {
            var now = AppClock.now();
            int claimed = outbox.claim(ids, token, now, now.plusSeconds(60));
            if (claimed == 0) {
                return 0;
            }
            // 正常路径不回查，只有与其他实例交错领取时才确认每条消息的归属。
            var owned = claimed == ids.size() ? ids : outbox.owned(ids, token);
            var hidden = restrictedFrames(rows);
            List<Long> sent = new java.util.ArrayList<>();
            for (BizOutboxDO row : rows) {
                if (owned.contains(row.getId()) && (hidden.contains(row.getId()) || deliver(row, token))) {
                    sent.add(row.getId());
                }
            }
            return sent.isEmpty() ? 0 : outbox.markSent(sent, token, AppClock.now());
        } catch (RuntimeException ex) {
            LOG.warn("出站任务状态更新失败，等待补偿 ids={}", ids, ex);
            return 0;
        }
    }

    /** 同一收件人的旧关注帧可能在拉黑后才补发。按批查询，跳过已失效的私人通知。 */
    private java.util.Set<Long> restrictedFrames(List<BizOutboxDO> rows) {
        var peers = new java.util.HashMap<Long, String>();
        for (var row : rows) {
            if (OutboxFrameType.USER_FOLLOWED.wire().equals(row.getMessageType())
                    || OutboxFrameType.USER_RELATION_CHANGED.wire().equals(row.getMessageType())) {
                var body = JsonUtils.readRequired(json, row.getPayload(), ObjectNode.class);
                String peer = body.path("userId").asText();
                if (!peer.isBlank()) {
                    peers.put(row.getId(), peer);
                }
            }
        }
        if (peers.isEmpty()) {
            return java.util.Set.of();
        }
        var hidden = blacklist.restrictedUsers(rows.getFirst().getUserId(), peers.values());
        peers.values().retainAll(hidden);
        return peers.keySet();
    }

    /** 发布和断线补发使用相同的事件号，便于接收端去重。 */
    String frame(BizOutboxDO row) {
        ObjectNode body = JsonUtils.readRequired(json, row.getPayload(), ObjectNode.class);
        body.put("eventId", row.getId().toString());
        return JsonUtils.write(json, body);
    }

    /** 单条失败独立退避，其余帧仍能发布。 */
    private boolean deliver(BizOutboxDO row, String token) {
        try {
            presence.publishPush(new PresencePushNotice(row.getUserId(), frame(row)).payload());
            return true;
        } catch (RuntimeException ex) {
            outbox.retry(row.getId(), token, AppClock.now(), Math.max(1, maxAttempts), ex.getClass().getSimpleName());
            LOG.warn("出站帧发布失败 id={}", row.getId());
            return false;
        }
    }
}
