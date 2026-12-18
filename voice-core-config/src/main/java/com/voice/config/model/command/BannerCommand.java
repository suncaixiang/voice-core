package com.voice.config.model.command;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 新增或修改 Banner。图片存对象键。修改时图片或跳转目标为空表示保留原来的值。
 *
 * @author scx
 */
@Data
public class BannerCommand {
    /** 位置，HOME 或 DISCOVER。 */
    private String placement;
    /** 后台列表辨认用的标题。客户端不返回。 */
    private String title;
    /** Banner 图对象键。新增必填。修改为空则保留原来的键。 */
    private String imageKey;
    /** INTERNAL、EMBEDDED_H5 或 EXTERNAL。 */
    private String jumpType;
    /** 内部页面编码。两种 H5 留空。 */
    private String pageCode;
    /** 房间号、8 位用户号或 https 地址。修改为空则保留原来的目标。 */
    private String jumpTarget;
    /** 1 启用，0 停用。 */
    private Integer enabled;
    /** 排序，小的在前。 */
    private Integer sort;
    /** 开始时间，GMT+3。空表示不限制这一端。 */
    private LocalDateTime startAt;
    /** 结束时间，GMT+3。空表示不限制这一端。 */
    private LocalDateTime endAt;
}
