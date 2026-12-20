package com.voice.user.service.impl;

import com.voice.user.model.RelationLimits;
import com.voice.config.dataobject.UserSettingDO;
import com.voice.config.service.UserSettingService;
import com.voice.user.service.UserRelationLimitService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

/**
 * 展示读取缓存，实际新增关注直接读取库内上限。
 *
 * @author scx
 */
@Service
public class UserRelationLimitServiceImpl implements UserRelationLimitService {
    /** 没有配置时的关注上限。 */
    static final int DEFAULT_FOLLOWING = 1000;
    /** 没有配置时的好友上限。 */
    static final int DEFAULT_FRIEND = 500;

    /** 用户设置。 */
    @Resource
    private UserSettingService settings;

    /** 一次读取，避免互关双方使用不同版本的上限。 */
    @Override
    public RelationLimits current() {
        return limits(settings.cached());
    }

    @Override
    public RelationLimits forFollow() {
        return limits(settings.get());
    }

    /** 双方共享本次读到的上限，空值沿用原有缺省规则。 */
    private static RelationLimits limits(UserSettingDO setting) {
        UserSettingDO row = setting == null ? new UserSettingDO() : setting;
        return new RelationLimits(positive(row.getFollowingLimit(), DEFAULT_FOLLOWING),
                positive(row.getFriendLimit(), DEFAULT_FRIEND));
    }

    /**
     * 配置为空或小于 1 时用缺省上限。
     *
     * @param value    用户设置里的上限
     * @param fallback 缺省
     * @return 至少为 1
     */
    private static int positive(Integer value, int fallback) {
        // 配置为空或小于 1 时用缺省上限，避免 0 把所有关注都拒绝。
        if (value == null || value < 1) {
            return fallback;
        }
        return value;
    }
}
