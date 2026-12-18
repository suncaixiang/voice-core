package com.voice.user.service;

import com.voice.user.dataobject.BizOutboxDO;
import com.voice.user.enums.OutboxFrameType;

/**
 * 同事务写入待发布帧，提交后发 Redis。失败退避重试，到达上限后进入 FAILED。
 *
 * @author scx
 */
public interface BizOutboxPublisher {
    /**
     * 写入一条待发布帧，并在事务提交后尝试发布。
     *
     * @param userId   接收人
     * @param messageType 出站帧 type
     * @param payload     发给客户端的 JSON
     */
    void enqueue(String userId, OutboxFrameType messageType, String payload);

    /**
     * 发布这一行。成功则改成 SENT。失败后退避重试，达上限标记 FAILED。
     *
     * @param row 待发布行
     * @return 已经发出为 true
     */
    boolean publish(BizOutboxDO row);

    /**
     * 取出待发布行并补发。
     *
     * @return 本次发出条数
     */
    int flushPending();
}
