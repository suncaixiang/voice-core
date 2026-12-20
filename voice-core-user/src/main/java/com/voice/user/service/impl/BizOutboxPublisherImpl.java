package com.voice.user.service.impl;

import com.voice.common.text.AppClock;
import com.voice.common.transaction.AfterCommit;
import com.voice.user.dao.BizOutboxMapper;
import com.voice.user.dataobject.BizOutboxDO;
import com.voice.user.enums.OutboxFrameType;
import com.voice.user.enums.OutboxStatus;
import com.voice.user.manager.CommittedTasks;
import com.voice.user.model.OutboxFrame;
import com.voice.user.service.BizOutboxPublisher;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Outbox 写入和 Redis 发布。发布失败不回滚业务。
 *
 * @author scx
 */
@Service
public class BizOutboxPublisherImpl implements BizOutboxPublisher {
    /** 写入并扫描待投递事件。 */
    @Resource
    private BizOutboxMapper outbox;
    /** 即时投递和定时补偿共用同一领取流程。 */
    @Resource
    private BizOutboxDelivery delivery;
    /** 提交回调不得占用原连接等待新事务。 */
    @Resource
    private CommittedTasks tasks;

    /** 一次补发条数。 */
    @org.springframework.beans.factory.annotation.Value("${voice.outbox.batch-size:100}")
    private int batchSize = 100;

    /**
     * 先落库，提交后按用户有序入队。使用本次新建且不再修改的消息，避免额外查询。
     */
    @Override
    public void enqueue(String userId, OutboxFrameType messageType, String payload) {
        enqueueBatch(userId, List.of(new OutboxFrame(messageType, payload)));
    }

    /** 各帧保留独立的事件编号，提交成功才按接收人唤醒一次。 */
    @Override
    public void enqueueBatch(String userId, List<OutboxFrame> frames) {
        List<BizOutboxDO> rows = new java.util.ArrayList<>();
        for (OutboxFrame frame : frames) {
            BizOutboxDO row = new BizOutboxDO();
            row.setUserId(userId);
            row.setMessageType(frame.type().wire());
            row.setPayload(frame.payload());
            row.setStatus(OutboxStatus.PENDING.name());
            row.setCreated(AppClock.now());
            outbox.insertPending(row);
            rows.add(row);
        }
        // 主键未回填时整组留给补偿，避免后续消息先行发布。
        if (!rows.isEmpty() && rows.stream().allMatch(row -> row.getId() != null)) {
            AfterCommit.run(() -> tasks.publish(userId, () -> delivery.publish(rows)));
        }
    }

    /** 扫描结果已有主键顺序。每次最多领取一次关注的三条帧，避免积压时整组租期过长。 */
    @Override
    public int flushPending() {
        var rows = outbox.listPending(Math.clamp(batchSize, 1, 1000), AppClock.now());
        var groups = rows.stream().collect(java.util.stream.Collectors.groupingBy(BizOutboxDO::getUserId,
                java.util.LinkedHashMap::new, java.util.stream.Collectors.toList()));
        int sent = 0;
        for (var group : groups.values()) {
            for (int start = 0; start < group.size(); start += 3) {
                sent += delivery.publish(group.subList(start, Math.min(start + 3, group.size())));
            }
        }
        return sent;
    }
}
