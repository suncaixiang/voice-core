package com.voice.user.model;

import com.voice.user.enums.OutboxFrameType;

/**
 * 同一接收人的待发送帧，持久化后每一帧独立取得事件编号。
 *
 * @param type 帧类型
 * @param payload 已序列化的业务内容
 * @author scx
 */
public record OutboxFrame(OutboxFrameType type, String payload) {
}
