package com.voice.user.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voice.common.text.AppClock;
import com.voice.common.text.JsonUtils;
import com.voice.common.transaction.AfterCommit;
import com.voice.user.dao.BizOutboxMapper;
import com.voice.user.dataobject.BizOutboxDO;
import com.voice.user.enums.OutboxFrameType;
import com.voice.user.enums.OutboxStatus;
import com.voice.user.model.PresencePushNotice;
import com.voice.user.service.BizOutboxPublisher;
import com.voice.user.service.UserPresenceService;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Outbox 写入和 Redis 发布。发布失败不回滚业务。
 *
 * @author scx
 */
@Service
public class BizOutboxPublisherImpl implements BizOutboxPublisher {
    /** 日志。 */
    private static final Logger LOG = LoggerFactory.getLogger(BizOutboxPublisherImpl.class);
    /** 一次补发条数。 */
    @org.springframework.beans.factory.annotation.Value("${voice.outbox.batch-size:100}")
    private int batchSize = 100;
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

    /**
     * 先落库。有事务时提交后再发，没有事务时立刻发。
     */
    @Override
    public void enqueue(String userId, OutboxFrameType messageType, String payload) {
        // 没有帧类型无法让对端分发，这种调用是程序错误。
        if (messageType == null) {
            throw new IllegalArgumentException("messageType");
        }
        BizOutboxDO row = new BizOutboxDO();
        row.setUserId(userId);
        row.setMessageType(messageType.wire());
        row.setPayload(payload);
        row.setStatus(OutboxStatus.PENDING.name());
        row.setCreated(AppClock.now());
        outbox.insertPending(row);
        Long id = row.getId();
        if (id == null) {
            // 没拿到主键就无法标记已发送，留给定时任务按 PENDING 再补。
            LOG.warn("outbox insert did not return id");
            return;
        }
        // 事务未提交时对端可能先收到帧再查库，所以等提交后再发。
        AfterCommit.run(() -> publish(row));
    }

    /** 先抢占再投递。数据库异常等待租期到期，不能把已提交业务返回成失败。 */
    @Override
    public boolean publish(BizOutboxDO row) {
        if (row == null || row.getId() == null || row.getUserId() == null) {
            return false;
        }
        String token = java.util.UUID.randomUUID().toString();
        try {
            var now = AppClock.now();
            if (outbox.claim(row.getId(), token, now, now.plusSeconds(60)) != 1) {
                return false;
            }
            return deliver(row, token);
        } catch (RuntimeException ex) {
            LOG.warn("出站任务状态更新失败，等待补偿 id={}", row.getId(), ex);
            return false;
        }
    }

    /** 事件编号随原帧一起发送，发布后宕机的重复消息由接收方去重。 */
    private boolean deliver(BizOutboxDO row, String token) {
        try {
            // 只有完整的对象帧才能追加事件编号，解析失败仍由原有重试流程接管。
            ObjectNode body = JsonUtils.readRequired(json, row.getPayload(), ObjectNode.class);
            body.put("eventId", row.getId().toString());
            presence.publishPush(new PresencePushNotice(row.getUserId(), JsonUtils.write(json, body)).payload());
        } catch (RuntimeException ex) {
            outbox.retry(row.getId(), token, AppClock.now(), Math.max(1, maxAttempts), ex.getClass().getSimpleName());
            LOG.warn("出站帧发布失败 id={}", row.getId());
            return false;
        }
        return outbox.markSent(row.getId(), token, AppClock.now()) == 1;
    }

    /**
     * 按主键顺序补发未发布行。
     */
    @Override
    public int flushPending() {
        List<BizOutboxDO> rows = outbox.listPending(Math.clamp(batchSize, 1, 1000), AppClock.now());
        int sent = 0;
        for (BizOutboxDO row : rows) {
            // 这一条没发出去就先不计，下一轮还会扫到同一行。
            if (publish(row)) {
                sent++;
            }
        }
        return sent;
    }
}
