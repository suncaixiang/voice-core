package com.voice.config.model;

import com.voice.common.api.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 国家分页查询。空条件表示不筛选。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class CountryQuery extends PageParam {
    /** 名称，模糊匹配。 */
    private String name;
    /** 二位代码，精确匹配。 */
    private String alpha2;
    /** 电话区号，精确匹配，不含加号。 */
    private String dialCode;
    /** 1 启用，0 停用。空表示不限。 */
    private Integer enabled;
}
