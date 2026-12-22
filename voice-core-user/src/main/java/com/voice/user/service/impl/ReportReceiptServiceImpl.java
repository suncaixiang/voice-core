package com.voice.user.service.impl;

import com.voice.user.dao.BizOutboxMapper;
import com.voice.user.enums.OutboxFrameType;
import com.voice.user.service.ReportReceiptService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

/**
 * 复用出站记录保存未接收的回执，客户端确认后结束该事件的投递。
 *
 * @author scx
 */
@Service
public class ReportReceiptServiceImpl implements ReportReceiptService {
    /** 接收者和事件类型必须同时匹配。 */
    @Resource
    private BizOutboxMapper outbox;
    /** 复用实时发送的帧格式及事件号。 */
    @Resource
    private BizOutboxDelivery delivery;

    @Override
    public String next(String userId) {
        var row = outbox.firstUnconfirmed(userId, OutboxFrameType.REPORT_RECEIVED.wire());
        return row == null ? null : delivery.frame(row);
    }

    @Override
    public String acknowledge(String userId, long eventId) {
        // 每次最多补发一条，重复或越权确认不能触发重放。
        int changed = outbox.acknowledge(userId, OutboxFrameType.REPORT_RECEIVED.wire(), eventId);
        return changed == 1 ? next(userId) : null;
    }
}
