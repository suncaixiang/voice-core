package com.voice.user.im.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 声网 IM 账号，对应 user_im_account。
 *
 * @author scx
 */
@Data
@TableName("user_im_account")
public class UserImAccountDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 8 位用户号。 */
    private String userId;
    /** 声网 username。 */
    private String imUserId;
    /** 声网返回的 uuid。 */
    private String providerUuid;
    /** 注册状态，见 {@link com.voice.user.im.enums.ImRegisterStatus}。 */
    private String registerStatus;
    /** 远端注册成功时间。 */
    private LocalDateTime registeredAt;
    /** 创建时间。 */
    private LocalDateTime created;
    /** 更新时间。 */
    private LocalDateTime modified;
}
