package com.voice.user.service.impl;

import com.voice.common.text.AppClock;
import com.voice.user.dao.UserMomentLikeMapper;
import com.voice.user.dao.UserMomentMapper;
import org.springframework.stereotype.Component;

/**
 * 只在点赞关系实际变化后调整动态计数。
 *
 * @author scx
 */
@Component
class MomentLikeWriter {
    /** 点赞关系。 */
    private final UserMomentLikeMapper likes;
    /** 动态计数。 */
    private final UserMomentMapper moments;

    /** 点赞关系与动态计数在同一事务内写入。 */
    MomentLikeWriter(UserMomentLikeMapper likes, UserMomentMapper moments) {
        this.likes = likes;
        this.moments = moments;
    }

    /**
     * 未删除动态才能点赞。已经赞过不再加计数。
     */
    void like(long id, String userId) {
        // INSERT IGNORE 撞唯一键时返回 0，重复点赞不算一次新赞。
        if (likes.insertIgnore(id, userId, AppClock.now()) > 0) {
            MomentChecks.countChanged(moments.incrementLikeCount(id));
        }
    }

    /**
     * 只取消本人的赞。没有赞过不报错。
     */
    void unlike(long id, String userId) {
        // 没赞过删除 0 行，计数不动。
        if (likes.deleteByMomentAndUser(id, userId) > 0) {
            MomentChecks.countChanged(moments.decrementLikeCount(id));
        }
    }
}
