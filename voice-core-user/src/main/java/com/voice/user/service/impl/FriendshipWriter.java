package com.voice.user.service.impl;

import com.voice.user.dao.UserFriendMapper;
import org.springframework.stereotype.Component;

/**
 * 在调用方持有双方账号锁的事务内维护双方好友记录，确保名单与计数一致。
 *
 * @author scx
 */
@Component
class FriendshipWriter {
    /** 同一对好友必须同时出现在彼此的名单中。 */
    private final UserFriendMapper friends;

    /** 关注和黑名单写入共用相同的双向约束。 */
    FriendshipWriter(UserFriendMapper friends) {
        this.friends = friends;
    }

    /** 两条关注均已生效后，使用实际落库的关注时间及编号建立好友关系。 */
    void establish(String actor, String peer) {
        // 任一方向缺失都不能提交新增好友的计数和通知。
        if (friends.insertPair(actor, peer) != 2) {
            throw new IllegalStateException("建立好友关系时缺少双向有效关注");
        }
    }

    /** 仅在已确认有效互关失效时调用，异常时随原业务事务回滚。 */
    void remove(String actor, String peer) {
        // 双方账号已锁定，影响行数异常说明存量好友与关注不一致。
        if (friends.deletePair(actor, peer) != 2) {
            throw new IllegalStateException("解除好友关系时双向记录不完整");
        }
    }
}
