package com.voice.config.service.impl;

import com.voice.config.model.ConfigChange;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.Texts;
import com.voice.config.cache.UserSettingCache;
import com.voice.config.dao.UserSettingMapper;
import com.voice.config.dataobject.UserSettingDO;
import com.voice.config.model.command.UserSettingCommand;
import com.voice.config.service.UserSettingService;
import com.voice.infrastructure.media.ImageScene;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

/**
 * 用户设置。全表只有一行，可以查看和修改，不能新增或删除。
 *
 * @author scx
 */
@Service
public class UserSettingServiceImpl implements UserSettingService {
    private static final long SETTING_ID = 1L;
    @Resource
    private UserSettingMapper settings;
    /** APP 读取的整份设置。修改后清掉。 */
    @Resource
    private UserSettingCache cache;

    /**
     * 读取唯一的一行。没有这一行时拒绝，不自动补一行。
     */
    @Override
    public UserSettingDO get() {
        UserSettingDO row = settings.getSingleton();
        // 全表只有种子那一行。没有时不自动插入，避免运行中冒出一份默认上限。
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户设置不存在");
        }
        return row;
    }

    /**
     * 完整校验四项上限和五张默认图，全部通过后再写库并清理缓存。
     */
    @Override
    @org.springframework.transaction.annotation.Transactional(transactionManager = "userTransactionManager")
    public ConfigChange<UserSettingCommand> update(UserSettingCommand command) {
        UserSettingDO current = settings.lockSingleton();
        if (current == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户设置不存在");
        }
        UserSettingDO row = new UserSettingDO();
        row.setId(SETTING_ID);
        row.setDeviceRegisterLimit(requireLimit(command.getDeviceRegisterLimit(), "同一设备注册上限至少为 1"));
        row.setIpRegisterLimit(requireLimit(command.getIpRegisterLimit(), "同一 IP 注册上限至少为 1"));
        row.setDefaultBackgroundKey(image(command.getDefaultBackgroundKey(), "默认背景图不正确"));
        row.setDefaultMomentKey(image(command.getDefaultMomentKey(), "默认动态图不正确"));
        row.setDefaultAvatarMaleKey(image(command.getDefaultAvatarMaleKey(), "男生默认头像不正确"));
        row.setDefaultAvatarFemaleKey(image(command.getDefaultAvatarFemaleKey(), "女生默认头像不正确"));
        row.setDefaultAvatarUndisclosedKey(image(command.getDefaultAvatarUndisclosedKey(), "不愿透露的默认头像不正确"));
        row.setFollowingLimit(requireLimit(command.getFollowingLimit(), "关注上限至少为 1"));
        row.setFriendLimit(requireLimit(command.getFriendLimit(), "好友上限至少为 1"));
        // 并发把这一行删掉时，不能清缓存后假装保存成功。
        if (settings.update(row) == 0) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户设置不存在");
        }
        cache.clear();
        return new ConfigChange<>(current.clone(UserSettingCommand.class), row.clone(UserSettingCommand.class));
    }

    /**
     * 读取 APP 使用的整份设置。先读缓存，内容就是数据库里的那一行。
     */
    @Override
    public UserSettingDO cached() {
        return cache.current();
    }

    /**
     * 按场景和性别取默认图。先读缓存，没有配置时为空。
     */
    @Override
    public String defaultImage(ImageScene scene, String gender) {
        return DefaultImages.key(cached(), scene, gender);
    }

    /** 所有上限都必须是正整数。 */
    private static int requireLimit(Integer value, String message) {
        // 上限至少为 1。0 会让注册或关注全部被拒绝。
        if (value == null || value < 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, message);
        }
        return value;
    }

    /**
     * 保存时每张默认图都必须使用运营后台上传的对象键。
     */
    private static String image(String key, String message) {
        // 历史设置允许暂未配置，再次保存时必须补齐，禁止写入空值或用户上传的图片。
        String text = Texts.blankToNull(key);
        if (!ImageScene.ADMIN.matches(text)) {
            throw new BizException(ErrorCode.BAD_REQUEST, message);
        }
        return text;
    }
}
