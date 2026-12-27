package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 正式账号的单次第三方登录或游客转正记录。
 *
 * @author scx
 */
@Getter
@Setter
@TableName("user_login_record")
public class UserLoginRecordDO {
    /** 自增主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 本次完成授权的 8 位用户号。 */
    private String userId;
    /** 经请求头校验的设备号。 */
    private String deviceId;
    /** 本次实际使用的登录平台，见 {@link com.voice.user.enums.LoginMethod}。 */
    private String loginMethod;
    /** 客户端平台。 */
    private String platform;
    /** App 版本号。 */
    private String appVersion;
    /** 手机机型，未上报时为空。 */
    private String deviceModel;
    /** 操作系统版本，未上报时为空。 */
    private String osVersion;
    /** 客户端语言标签。 */
    private String clientLanguage;
    /** 服务端解析的登录 IP。 */
    private String loginIp;
    /** 数据库记录的本次登录或转正时间。 */
    private LocalDateTime created;
    /** 数据库维护的更新时间。 */
    private LocalDateTime modified;
}
