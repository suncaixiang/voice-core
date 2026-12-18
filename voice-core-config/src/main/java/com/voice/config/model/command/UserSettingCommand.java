package com.voice.config.model.command;

import lombok.Data;

/**
 * 全量修改用户设置，四项上限和五个默认图对象键均必填。
 *
 * @author scx
 */
@Data
public class UserSettingCommand {
    /** 同一设备允许注册的普通用户数量。 */
    private Integer deviceRegisterLimit;
    /** 同一 IP 允许注册的普通用户数量。 */
    private Integer ipRegisterLimit;
    /** 默认背景图对象键。 */
    private String defaultBackgroundKey;
    /** 默认动态图对象键。 */
    private String defaultMomentKey;
    /** 男生默认头像对象键。 */
    private String defaultAvatarMaleKey;
    /** 女生默认头像对象键。 */
    private String defaultAvatarFemaleKey;
    /** 不愿透露性别时的默认头像对象键。 */
    private String defaultAvatarUndisclosedKey;
    /** 普通账号最多关注人数。 */
    private Integer followingLimit;
    /** 普通账号最多好友人数。 */
    private Integer friendLimit;
}
