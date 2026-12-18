package com.voice.config.model;

import lombok.Data;

/**
 * 传给 Mapper 的 Banner 筛选条件。页码由 MyBatis-Plus 的 Page 携带。
 *
 * @author scx
 */
@Data
public class BannerPageQuery {
    /** 位置。空表示不限。 */
    private String placement;
    /** 启用状态。空表示不限。 */
    private Integer enabled;
}
