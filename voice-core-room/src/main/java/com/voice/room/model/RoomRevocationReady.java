package com.voice.room.model;


/**
 * 房间会话已被强制清理，通知应用立即调度声网撤权。
 *
 * @author scx
 */
public record RoomRevocationReady(
        /** 已进入队列的声网撤权任务标识。 */
        String task) {
}
