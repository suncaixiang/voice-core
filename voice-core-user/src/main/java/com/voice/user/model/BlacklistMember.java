package com.voice.user.model;

import java.time.LocalDateTime;
/**
 * 个人黑名单条目，不含对方在线状态。
 *
 * @param created 拉黑时间
 * @param id 分页主键
 * @param userId 目标用户号
 * @param nickname 昵称
 * @param avatarKey 公开头像键
 * @author scx
 */
public record BlacklistMember(long id, LocalDateTime created, String userId, String nickname, String avatarKey) {
}
