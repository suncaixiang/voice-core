package com.voice.room.service;


/**
 * 房间事件补偿入口。
 *
 * @author scx
 */
public interface RoomEventRetryService {
    /** 处理一批到期的通知和退房任务。 */
    void retry();
}
