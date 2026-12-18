package com.voice.user.service;

import com.voice.user.model.RelationLimits;

/**
 * 关注和好友上限。本期只读 user_setting 的普通账号上限。
 *
 * @author scx
 */
public interface UserRelationLimitService {
    /** 单次业务操作复用同一份关注和好友上限。 */
    RelationLimits current();
}
