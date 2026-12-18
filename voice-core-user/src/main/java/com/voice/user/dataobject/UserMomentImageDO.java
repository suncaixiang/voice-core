package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 动态图片，对应 voice.user_moment_image。绑定后不再更换。
 *
 * @author scx
 */
@Data
@TableName("user_moment_image")
public class UserMomentImageDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 动态主键。 */
    private Long momentId;
    /** 图片资源主键。 */
    private Long resourceId;
    /** 对象键。 */
    private String objectKey;
    /** 顺序，0 到 8。 */
    private Integer sort;
    /** 该图审核状态。 */
    private String status;
    /** 绑定时间。 */
    private LocalDateTime created;
    /** 更新时间。 */
    private LocalDateTime modified;
}
