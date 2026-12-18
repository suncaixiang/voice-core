package com.voice.config.model;

import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 已启用的 Banner。缓存里按位置存这份，读取时再按时间判断是否生效。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class BannerItem extends AbstractObject {
    /** 主键。 */
    private Long id;
    /** Banner 图对象键。 */
    private String imageKey;
    /** 打开方式。 */
    private String jumpType;
    /** 内部页面编码。两种 H5 为空。 */
    private String pageCode;
    /** 房间号、8 位用户号或 https 地址。 */
    private String jumpTarget;
    /** 排序，小的在前。 */
    private Integer sort;
    /** 开始时间，GMT+3。空表示不限制这一端。 */
    private LocalDateTime startAt;
    /** 结束时间，GMT+3。空表示不限制这一端。 */
    private LocalDateTime endAt;
}
