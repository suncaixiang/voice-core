package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.dao.UserRedDotMapper;
import com.voice.user.dataobject.UserRedDotDO;
import com.voice.user.enums.RedDotType;
import com.voice.user.model.RedDotSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 红点版本只增不减。已读不能超过最新版本，也不能回退。
 *
 * @author scx
 */
class RedDotServiceImplTest {
    private final UserRedDotMapper mapper = mock(UserRedDotMapper.class);
    private final RedDotServiceImpl redDots = new RedDotServiceImpl();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(redDots, "redDots", mapper);
    }

    @Test
    void missingRowIsVersionZero() {
        when(mapper.getByUserAndType("1", "FOLLOWER")).thenReturn(null);
        RedDotSnapshot snapshot = redDots.get("1", RedDotType.FOLLOWER);
        assertFalse(snapshot.hasRedDot());
        assertEquals(0L, snapshot.unreadCount());
        assertEquals(0L, snapshot.getLatestVersion());
    }

    @Test
    void unreadIsLatestMinusRead() {
        when(mapper.getByUserAndType("1", "FOLLOWER")).thenReturn(row(5L, 2L));
        RedDotSnapshot snapshot = redDots.get("1", RedDotType.FOLLOWER);
        assertTrue(snapshot.hasRedDot());
        assertEquals(3L, snapshot.unreadCount());
    }

    @Test
    void markReadRejectsVersionAboveLatest() {
        when(mapper.getByUserAndType("1", "FOLLOWER")).thenReturn(row(3L, 1L));
        BizException ex = assertThrows(BizException.class, () -> redDots.markRead("1", RedDotType.FOLLOWER, 4L));
        assertEquals(ErrorCode.BAD_REQUEST, ex.errorCode());
        verify(mapper, never()).markRead(anyString(), any(), anyLong(), any());
    }

    @Test
    void markReadDoesNotGoBackwards() {
        when(mapper.getByUserAndType("1", "FOLLOWER")).thenReturn(row(5L, 3L), row(5L, 3L));
        RedDotSnapshot snapshot = redDots.markRead("1", RedDotType.FOLLOWER, 2L);
        verify(mapper).markRead(eq("1"), eq("FOLLOWER"), eq(2L), any());
        assertEquals(3L, snapshot.getReadVersion());
        assertEquals(5L, snapshot.getLatestVersion());
    }

    @Test
    void listFillsMissingTypesWithZero() {
        UserRedDotDO follower = row(2L, 0L);
        follower.setRedDotType("FOLLOWER");
        when(mapper.listByUserId("1")).thenReturn(List.of(follower));
        List<RedDotSnapshot> items = redDots.list("1");
        assertEquals(3, items.size());
        assertEquals(RedDotType.FOLLOWING, items.get(0).getType());
        assertEquals(0L, items.get(0).getLatestVersion());
        assertEquals(2L, items.get(1).getLatestVersion());
        assertEquals(RedDotType.FRIEND, items.get(2).getType());
    }

    private static UserRedDotDO row(long latest, long read) {
        UserRedDotDO row = new UserRedDotDO();
        row.setLatestVersion(latest);
        row.setReadVersion(read);
        row.setRedDotType("FOLLOWER");
        return row;
    }
}
