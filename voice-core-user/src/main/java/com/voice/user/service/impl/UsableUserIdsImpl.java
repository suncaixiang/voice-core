package com.voice.user.service.impl;

import com.voice.config.service.UsableUserIds;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

/**
 * 按 8 位用户号判断账号还能不能配到 Banner。已注销和不存在都不行，封禁可以。
 *
 * @author scx
 */
@Service
public class UsableUserIdsImpl implements UsableUserIds {
    /** 用户账号。 */
    @Resource
    private UserAccountMapper accounts;

    /**
     * 账号存在且未注销时可以配置。
     */
    @Override
    public boolean usable(String userId) {
        // 空号配不上账号，不能出现在 Banner 上。
        if (userId == null || userId.isBlank()) {
            return false;
        }
        UserAccountDO account = accounts.getByUserId(userId);
        return account != null && stillUsable(account.getStatus());
    }

    /**
     * 已注销不能再配置。封禁、未完成资料和正常账号都可以。
     *
     * @param status 账号状态
     * @return 未注销时为 true
     */
    static boolean stillUsable(String status) {
        return status != null && !AccountStatus.CANCELLED.matches(status);
    }
}
