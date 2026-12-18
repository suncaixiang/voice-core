package com.voice.config.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 国家/地区，对应 voice.country。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
@TableName("country")
public class CountryDO extends AbstractObject {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 国家/地区名称。 */
    private String name;
    /** 二位代码，大写。 */
    private String alpha2;
    /** 三位代码，大写。 */
    private String alpha3;
    /** 数字代码，保留前导零。 */
    private String numericCode;
    /** 电话区号，不含加号。 */
    private String dialCode;
    /** 旗帜对象键。 */
    private String flagKey;
    /** 1 启用，0 停用。 */
    private Integer enabled;
    /** 排序，小的在前。 */
    private Integer sort;
    /** 创建时间。 */
    private LocalDateTime created;
    /** 更新时间。 */
    private LocalDateTime modified;
}
