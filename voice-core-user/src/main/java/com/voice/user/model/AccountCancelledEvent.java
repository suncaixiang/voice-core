package com.voice.user.model;

/**
 * 账号首次注销时在业务事务内通知关联模块清理数据。
 *
 * @author scx
 */
public record AccountCancelledEvent(
        /** 已注销的八位用户号。 */
        String userId) {
}
