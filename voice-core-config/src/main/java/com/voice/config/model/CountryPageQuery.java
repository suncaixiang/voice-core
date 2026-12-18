package com.voice.config.model;

import lombok.Data;

/**
 * 传给 Mapper 的国家筛选条件。页码由 MyBatis-Plus 的 Page 携带。
 *
 * @author scx
 */
@Data
public class CountryPageQuery {
    /** 名称，已去掉 LIKE 通配符。 */
    private String name;
    /** 二位代码。 */
    private String alpha2;
    /** 电话区号。 */
    private String dialCode;
    /** 启用状态。空表示不限。 */
    private Integer enabled;
}
