package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户账号。
 *
 * @author scx
 */
@Data
@TableName("user_account")
public class UserAccountDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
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
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String avatarKey;
    /** 已公开的背景图对象键。专用更新语句支持默认图未配置时清空。 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String backgroundKey;
    /** 性别。游客为空。 */
    private String gender;
    /** 出生日期，格式 yyyy-MM-dd。按 GMT+3 判断是否满 18 岁。 */
    private String birthDate;
    /** 国家代码。 */
    private String countryCode;
    /** 注册设备号。用于设备注册名额。 */
    private String registerDeviceId;
    /** 注册 IP。用于 IP 注册名额。 */
    private String registerIp;
    /** 注册时间，业务时区 GMT+3。 */
    private LocalDateTime registeredAt;
    /** 资料完成时间，业务时区 GMT+3。未完成时为空。 */
    private LocalDateTime profileCompletedAt;
    /** 注销时间，业务时区 GMT+3。未注销时为空。 */
    private LocalDateTime cancelledAt;
    /** 最近一次登录时间，业务时区 GMT+3。 */
    private LocalDateTime lastLoginAt;
    /** 最近一次从离线变为在线的时间，业务时区 GMT+3。 */
    private LocalDateTime lastOnlineAt;
    /** 最近一次全部连接失效的时间，业务时区 GMT+3。 */
    private LocalDateTime lastOfflineAt;
    /** 更新时间，业务时区 GMT+3。 */
    private LocalDateTime modified;
}
