package com.voice.user.im.model;

import java.time.LocalDateTime;

/**
 * 仅持久化有序用户对，执行时重读实际限制。
 *
 * @param id 本次同步编号
 * @param lowerUserId 较小用户号
 * @param higherUserId 较大用户号
 * @param retryAt 再次领取时间
 * @param created 创建时间
 * @param modified 更新时间
 * @author scx
 */
public record ImBlacklistTask(long id, String lowerUserId, String higherUserId,
                              LocalDateTime retryAt, LocalDateTime created, LocalDateTime modified) {
}
