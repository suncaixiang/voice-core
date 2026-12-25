package com.voice.room.service;


/**
 * 房间解散清理、超时会话回收和声网撤权。
 *
 * @author scx
 */
public interface RoomLifecycleService {
    /**
     * 事务内正式解散并清理管理员、黑名单，提交后关闭准入并清理在线会话。
     */
    void close(String roomNo);

    /**
     * 按心跳截止时间清理超时会话。
     */
    void cleanup();

    /** 重新唤醒已解散但尚未完成回收的房间。 */
    void retryClosures();

    /** 优先领取本次拉黑的声网撤权任务。 */
    void revokeNow(String task);

    /**
     * 重试仍有效的声网撤权任务。
     */
    void revokeExpired();
}
