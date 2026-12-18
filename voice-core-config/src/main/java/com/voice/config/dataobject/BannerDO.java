package com.voice.config.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * Banner，对应 voice.banner。一条记录只属于一个展示位置。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
@TableName("banner")
public class BannerDO extends AbstractObject {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 位置，HOME 或 DISCOVER。 */
    private String placement;
    /** 后台列表辨认用的标题。客户端不返回。 */
    private String title;
    /** Banner 图对象键。 */
    private String imageKey;
    /** 打开方式。 */
    private String jumpType;
    /** 内部页面编码。两种 H5 为空。 */
    private String pageCode;
    /** 房间号、8 位用户号或 https 地址。 */
    private String jumpTarget;
    /** 1 启用，0 停用。 */
    private Integer enabled;
    /** 排序，小的在前。 */
    private Integer sort;
    /** 开始时间，GMT+3。空表示不限制这一端。 */
    private LocalDateTime startAt;
    /** 结束时间，GMT+3。空表示不限制这一端。 */
    private LocalDateTime endAt;
    /** 创建时间，GMT+3。 */
    private LocalDateTime created;
    /** 更新时间，GMT+3。 */
    private LocalDateTime modified;
}
