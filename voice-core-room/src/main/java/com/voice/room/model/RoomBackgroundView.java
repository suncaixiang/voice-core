package com.voice.room.model;

import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 房间背景图库查询结果，供客户端选图和后台管理使用。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class RoomBackgroundView extends AbstractObject {
    /** 主键。 */
    private Long id;
    /** 后台辨认用，客户端可展示。 */
    private String name;
    /** 运营图对象键。 */
    private String objectKey;
    /** 1 启用，0 停用。 */
    private Integer enabled;
    /** 排序，小的在前。 */
    private Integer sort;
    /** 创建时间。 */
    private LocalDateTime created;
    /** 更新时间。 */
    private LocalDateTime modified;
}
