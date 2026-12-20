package com.voice.room.service.impl;

import com.voice.config.model.ConfigChange;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.Texts;
import com.voice.infrastructure.redis.RedisObjectCache;
import com.voice.room.dao.RoomSettingMapper;
import com.voice.room.enums.RoomQueueMode;
import com.voice.room.enums.RoomSeatCount;
import com.voice.room.enums.RoomSeatMode;
import com.voice.room.model.RoomSetting;
import com.voice.room.service.RoomSettingService;
import com.voice.user.service.MediaResourceService;
import com.voice.user.util.AdminImages;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

/**
 * 管理单行房间设置，更新时不批量修改存量房间资料或管理员关系。
 *
 * @author scx
 */
@Service
public class RoomSettingServiceImpl implements RoomSettingService {
    /** 运营后台和 App 共用同一版本的房间配置。 */
    private static final String KEY = "config:room-setting";
    /** 房间设置读写。 */
    @Resource
    private RoomSettingMapper settings;
    /** 运营封面上传记录。 */
    @Resource
    private MediaResourceService resources;
    /** 公共版本化对象缓存。 */
    @Resource
    private RedisObjectCache cache;

    @Override
    public RoomSetting get() {
        RoomSetting setting = settings.getSingleton();
        // 缺少初始化记录时明确报错，避免后台和 App 使用不同的默认值。
        if (setting == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间设置不存在");
        }
        return setting;
    }

    @Override
    public RoomSetting cached() {
        return cache.getOrLoad(KEY, RoomSetting.class, this::get);
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(transactionManager = "userTransactionManager")
    public ConfigChange<RoomSetting> update(RoomSetting setting) {
        validateLimits(setting);
        validateModes(setting.getDefaultSeatMode(), setting.getDefaultQueueMode());
        String key = Texts.blankToNull(setting.getDefaultRoomCoverKey());
        setting.setDefaultRoomCoverKey(AdminImages.requireUploaded(resources, key, "默认房间封面不正确"));
        RoomSetting before = settings.lockSingleton();
        if (before == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间设置不存在");
        }
        // 未传上麦方式时只沿用锁内的值，审计和实际写入保持一致。
        if (setting.getDefaultSeatMode() == null) {
            setting.setDefaultSeatMode(before.getDefaultSeatMode());
        }
        if (settings.update(setting) == 0) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间设置不存在");
        }
        // 仅在数据库更新成功后切换版本，防止旧封面继续出现在列表中。
        cache.clear(KEY);
        return new ConfigChange<>(before, setting);
    }

    /** 管理员名额由运营指定，默认麦位数须符合房间支持的枚举。 */
    private static void validateLimits(RoomSetting setting) {
        if (setting == null || setting.getAdminLimit() == null || setting.getAdminLimit() < 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "管理员上限须为正整数");
        }
        if (!RoomSeatCount.supports(setting.getDefaultSeatCount())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不支持该默认麦位数");
        }
    }

    /** 上麦方式控制是否排麦，批准方式控制排麦后由谁确认。 */
    private static void validateModes(String mode, String queue) {
        if (mode != null && !RoomSeatMode.FREE.matches(mode) && !RoomSeatMode.QUEUE.matches(mode)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "默认上麦方式不正确");
        }
        if (!RoomQueueMode.AUTO.matches(queue) && !RoomQueueMode.MANUAL.matches(queue)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "默认排麦模式不正确");
        }
    }
}
