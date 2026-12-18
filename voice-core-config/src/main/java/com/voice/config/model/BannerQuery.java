package com.voice.config.model;

import lombok.Data;

/**
 * Banner 分页查询。空条件表示不筛选。
 *
 * @author scx
 */
@Data
public class BannerQuery {
    /** HOME 或 DISCOVER。空表示不限。 */
    private String placement;
    /** 1 启用，0 停用。空表示不限。 */
    private Integer enabled;
    /** 页码，从 1 开始。 */
    private Integer page;
    /** 每页条数。 */
    private Integer size;
}
