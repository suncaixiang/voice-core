package com.voice.user.service;

/**
 * 只向本人恢复未确认的举报回执，不开放举报历史查询。
 *
 * @author scx
 */
public interface ReportReceiptService {
    /** 连接恢复后返回最早的未确认回执，无积压时返回空。 */
    String next(String userId);

    /** 仅成功确认当前账号的事件后继续补发。 */
    String acknowledge(String userId, long eventId);
}
