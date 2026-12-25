package com.voice.user.model.command;

import com.voice.user.enums.LoginMethod;
import lombok.Data;

/**
 * 用第三方身份新建普通用户的参数。
 *
 * @author scx
 */
@Data
public class RegularAccountCommand {
    /** 登录方式。 */
    private LoginMethod provider;
    /** 平台侧用户号。 */
    private String subject;
    /** 平台邮箱。没有时为空。 */
    private String email;
    /** 平台昵称，不符合规则时存空。 */
    private String nickname;
    /** 三方头像转存后的对象键。没有时为空。 */
    private String avatarKey;
    /** 设备号。 */
    private String deviceId;
    /** 客户端 IP。 */
    private String ip;
}
