package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.config.dataobject.UserSettingDO;
import com.voice.config.service.UserSettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 关注和好友上限读用户设置。满员仍可关注陌生人。
 *
 * @author scx
 */
class UserRelationLimitServiceImplTest {
    private final UserSettingService settings = mock(UserSettingService.class);
    private final UserRelationLimitServiceImpl limits = new UserRelationLimitServiceImpl();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(limits, "settings", settings);
        UserSettingDO row = new UserSettingDO();
        row.setFollowingLimit(1000);
        row.setFriendLimit(500);
        when(settings.cached()).thenReturn(row);
    }

    @Test
    void nineHundredNinetyNineCanFollowAndOneThousandCannot() {
        limits.current().assertFollowing(999);
        BizException ex = assertThrows(BizException.class, () -> limits.current().assertFollowing(1000));
        assertEquals(ErrorCode.FOLLOWING_LIMIT_REACHED, ex.errorCode());
    }

    @Test
    void fourHundredNinetyNineCanBecomeFriendAndFiveHundredCannot() {
        limits.current().assertFriend(499);
        BizException mine = assertThrows(BizException.class, () -> limits.current().assertFriend(500));
        assertEquals(ErrorCode.FRIEND_LIMIT_REACHED, mine.errorCode());
        BizException target = assertThrows(BizException.class, () -> limits.current().assertTargetFriend(500));
        assertEquals(ErrorCode.TARGET_FRIEND_LIMIT_REACHED, target.errorCode());
    }

    @Test
    void missingSettingUsesDefaults() {
        when(settings.cached()).thenReturn(new UserSettingDO());
        assertEquals(1000, limits.current().followingLimit());
        assertEquals(500, limits.current().friendLimit());
    }

    /** 已提交的新配置仍未失效缓存时，新增关注使用库内的实际上限。 */
    @Test
    void followUsesFreshLimits() {
        var row = new UserSettingDO();
        row.setFollowingLimit(25);
        row.setFriendLimit(30);
        when(settings.get()).thenReturn(row);
        assertEquals(1000, limits.current().followingLimit());
        var actual = limits.forFollow();
        assertEquals(25, actual.followingLimit());
        assertEquals(30, actual.friendLimit());
        org.mockito.Mockito.verify(settings).get();
    }
}
