package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户红点，对应 voice.user_red_dot。
 *
 * @author scx
 */
@Data
@TableName("user_red_dot")
public class UserRedDotDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 8 位用户号。 */
    private String userId;
    /** 红点类型，见 {@link com.voice.user.enums.RedDotType}。 */
    private String redDotType;
    /** 最新版本。 */
    private Long latestVersion;
    /** 已读版本。 */
    private Long readVersion;
    /** 更新时间。 */
    private LocalDateTime modified;
}
