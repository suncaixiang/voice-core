package com.voice.user.model;

import com.voice.common.bean.AbstractObject;
import lombok.Getter;
import lombok.Setter;

/**
 * 本次认证使用的账号资料，不包含注册设备、IP 和登录轨迹。
 *
 * @author scx
 */
@Getter
@Setter
public class LoginAccount extends AbstractObject {
    /** 主键。 */
    private Long id;
    /** 对外的 8 位用户号。 */
    private String userId;
    /** 账号类型，见 {@link com.voice.user.enums.AccountType}。 */
    private String accountType;
    /** 账号状态，见 {@link com.voice.user.enums.AccountStatus}。 */
    private String status;
    /** 首次注册方式，当前绑定以 user_identity 为准，见 {@link com.voice.user.enums.LoginMethod}。 */
    private String loginMethod;
    /** 昵称。游客由系统生成。 */
    private String nickname;
    /** 简介。 */
    private String introduction;
    /** 已公开的头像对象键。注册后由专用更新语句写入，禁止整行更新覆盖审核结论。 */
    private String avatarKey;
    /** 已公开的背景图对象键。专用更新语句支持默认图未配置时清空。 */
    private String backgroundKey;
    /** 性别。游客为空。 */
    private String gender;
    /** 出生日期，格式 yyyy-MM-dd。按 GMT+3 判断是否满 18 岁。 */
    private String birthDate;
    /** 国家代码。 */
    private String countryCode;
}
