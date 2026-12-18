package com.voice.config.cache;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.config.dao.UserSettingMapper;
import com.voice.config.dataobject.UserSettingDO;
import com.voice.infrastructure.redis.RedisObjectCache;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

/**
 * 用户设置缓存。APP 和后台共用这一份，后台修改后清掉。
 *
 * @author scx
 */
@Component
public class UserSettingCache {
    /** 各端共享的单例设置。 */
    static final String KEY = "config:user-setting";
    /** 以完整设置对象为单位加载和失效。 */
    @Resource
    private RedisObjectCache cache;
    /** 读取唯一的用户设置行。 */
    @Resource
    private UserSettingMapper settings;

    /**
     * 取出整份用户设置。没有缓存时原样装入数据库里的那一行。没有这一行时拒绝。
     *
     * @return 缓存中的设置
     */
    public UserSettingDO current() {
        return cache.getOrLoad(KEY, UserSettingDO.class, this::load);
    }

    /** 缺失种子行时禁止缓存空设置。 */
    private UserSettingDO load() {
        UserSettingDO value = settings.getSingleton();
        if (value == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户设置不存在");
        }
        return value;
    }

    /**
     * 设置已经改过，丢掉缓存。下一次读取再装入。
     */
    public void clear() {
        cache.clear(KEY);
    }
}
