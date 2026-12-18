package com.voice.user.service.impl;

import com.voice.user.enums.AccountStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Banner 个人主页只拒绝已注销账号。
 *
 * @author scx
 */
class UsableUserIdsImplTest {
    @Test
    void cancelledAccountCannotBeConfigured() {
        assertFalse(UsableUserIdsImpl.stillUsable(null));
        assertFalse(UsableUserIdsImpl.stillUsable(AccountStatus.CANCELLED.name()));
        assertTrue(UsableUserIdsImpl.stillUsable(AccountStatus.BANNED.name()));
        assertTrue(UsableUserIdsImpl.stillUsable(AccountStatus.NORMAL.name()));
        assertTrue(UsableUserIdsImpl.stillUsable(AccountStatus.INCOMPLETE.name()));
    }
}
