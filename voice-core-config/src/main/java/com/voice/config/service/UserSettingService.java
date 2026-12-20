package com.voice.config.service;

import com.voice.config.model.ConfigChange;
import com.voice.config.dataobject.UserSettingDO;
import com.voice.config.model.command.UserSettingCommand;
import com.voice.infrastructure.media.ImageScene;

/**
 * 用户设置。全表只有一行，可以查看和修改，不能新增或删除。
 *
 * @author scx
 */
public interface UserSettingService {
    /**
     * 读取这一行设置。没有这一行时拒绝。
     *
     * @return 用户设置
     */
    UserSettingDO get();

    /**
     * 修改注册上限、关注上限、好友上限和默认图，并清掉 APP 使用的缓存。
     *
     * @param command 四项上限和五个默认图对象键，全部必填
     */
    ConfigChange<UserSettingCommand> update(UserSettingCommand command);

    /**
     * 读取 APP 使用的整份设置。先读缓存，没有缓存时再装入。
     *
     * @return 数据库里的那一行。没有这一行时拒绝
     */
    UserSettingDO cached();

    /**
     * 未通过时使用的默认图。先读缓存，仅头像按性别区分。
     *
     * @param scene  图片场景
     * @param gender 性别。男、女以外用不愿透露的头像
     * @return 对象键。没有配置时为空
     */
    String defaultImage(ImageScene scene, String gender);
}
