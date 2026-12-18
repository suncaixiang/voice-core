package com.voice.config.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 用户设置，对应 voice.user_setting。全表只保留 id 为 1 的一行。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
@TableName("user_setting")
public class UserSettingDO extends AbstractObject {
    /** 固定为 1。 */
    @TableId(type = IdType.INPUT)
    private Long id;
    /** 同一设备允许注册的普通用户数量。 */
    private Integer deviceRegisterLimit;
    /** 同一 IP 允许注册的普通用户数量。 */
    private Integer ipRegisterLimit;
    /** 默认背景图对象键。审核拒绝时写入用户背景图。 */
    private String defaultBackgroundKey;
    /** 默认动态图对象键。 */
    private String defaultMomentKey;
    /** 男生默认头像对象键。 */
    private String defaultAvatarMaleKey;
    /** 女生默认头像对象键。 */
    private String defaultAvatarFemaleKey;
    /** 不愿透露性别时的默认头像对象键。没有性别时也用这张。 */
    private String defaultAvatarUndisclosedKey;
    /** 普通账号最多关注人数。 */
    private Integer followingLimit;
    /** 普通账号最多好友人数。 */
    private Integer friendLimit;
    /** 创建时间。 */
    private LocalDateTime created;
    /** 更新时间。 */
    private LocalDateTime modified;
}
