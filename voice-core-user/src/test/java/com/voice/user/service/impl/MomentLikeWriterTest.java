package com.voice.user.service.impl;

import com.voice.user.dao.UserMomentLikeMapper;
import com.voice.user.dao.UserMomentMapper;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 重复点赞和取消点赞时，关系与动态统计必须同步变化。
 *
 * @author scx
 */
class MomentLikeWriterTest {
    /** 动态计数入口。 */
    private final UserMomentMapper moments = mock(UserMomentMapper.class);

    /** 重复点赞和重复取消只在关系发生实际变动时维护数量。 */
    @Test
    void repeatedLikesChangeCountsOnlyOnce() {
        var likes = mock(UserMomentLikeMapper.class);
        var writer = new MomentLikeWriter(likes, moments);
        when(likes.insertIgnore(eq(1L), eq("alice"), any())).thenReturn(1, 0);
        when(likes.deleteByMomentAndUser(1L, "alice")).thenReturn(1, 0);
        when(moments.incrementLikeCount(1L)).thenReturn(1);
        when(moments.decrementLikeCount(1L)).thenReturn(1);
        writer.like(1L, "alice");
        writer.like(1L, "alice");
        writer.unlike(1L, "alice");
        writer.unlike(1L, "alice");
        verify(moments).incrementLikeCount(1L);
        verify(moments).decrementLikeCount(1L);
    }
}
