package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 平台身份。把 Facebook、Google 或 Apple 的用户号绑到账号上。
 *
 * @author scx
 */
@Data
@TableName("user_identity")
public class UserIdentityDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 8 位用户号。 */
    private String userId;
    /** 平台：FACEBOOK、GOOGLE 或 APPLE。 */
    private String provider;
    /** 平台用户号。 */
    private String providerSubject;
    /** 平台邮箱。令牌里没有或未授权时为空。APP 不返回。 */
    private String email;
    /** 创建时间，由数据库维护。 */
    private LocalDateTime created;
    /** 更新时间，由数据库维护。 */
    private LocalDateTime modified;
}
