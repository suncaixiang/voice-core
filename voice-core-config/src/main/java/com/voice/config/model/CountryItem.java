package com.voice.config.model;

import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 已启用的国家。客户端列表和资料校验都用这一份。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class CountryItem extends AbstractObject {
    /** 主键。 */
    private Long id;
    /** 国家/地区名称。 */
    private String name;
    /** 二位代码。 */
    private String alpha2;
    /** 三位代码。 */
    private String alpha3;
    /** 数字代码，保留前导零。 */
    private String numericCode;
    /** 电话区号，不含加号。 */
    private String dialCode;
    /** 旗帜对象键。 */
    private String flagKey;
    /** 排序，小的在前。 */
    private Integer sort;
}
