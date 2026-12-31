package com.voice.user.model;

import com.voice.user.enums.UserBlacklistAction;

/**
 * 个人拉黑已在当前事务内变化，通知房间和消息模块同步。
 *
 * @param userId 发起人
 * @param targetUserId 目标用户
 * @param action 本次实际操作
 * @param restrictionChanged 双向互动限制是否发生变化
 * @author scx
 */
public record UserBlacklistChangedEvent(String userId, String targetUserId,
                                        UserBlacklistAction action, boolean restrictionChanged) {
}
