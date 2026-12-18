package com.voice.config.model.command;

import lombok.Data;

/**
 * 新增或修改国家。旗帜存对象键。修改时 flagKey 为空表示保留原来的键。
 *
 * @author scx
 */
@Data
public class CountryCommand {
    /** 国家/地区名称。 */
    private String name;
    /** 二位代码。 */
    private String alpha2;
    /** 三位代码。 */
    private String alpha3;
    /** 数字代码。 */
    private String numericCode;
    /** 电话区号，不含加号。 */
    private String dialCode;
    /** 旗帜对象键。新增必填。修改为空则保留原来的键。 */
    private String flagKey;
    /** 1 启用，0 停用。 */
    private Integer enabled;
    /** 排序，小的在前。 */
    private Integer sort;
}
