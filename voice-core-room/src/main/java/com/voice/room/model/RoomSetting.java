package com.voice.room.model;

import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 运营配置的全局房间设置。麦位相关默认值只在建房时写入房间资料。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class RoomSetting extends AbstractObject {
    /** 全局房间设置主键，固定为 1。 */
    private Long id;
    /** 审核未通过时展示的运营封面对象键。 */
    private String defaultRoomCoverKey;
    /** 每间房最多可任命的管理员人数。 */
    private Integer adminLimit;
    /** 建房时的上麦方式，FREE 自由上麦，QUEUE 排麦。 */
    private String defaultSeatMode;
    /** 排麦批准方式，AUTO 自动，MANUAL 手动。 */
    private String defaultQueueMode;
    /** 初始麦位数，支持 2、6、12、24。 */
    private Integer defaultSeatCount;
    /** 创建时间，UTC+3。 */
    private LocalDateTime created;
    /** 更新时间，UTC+3。 */
    private LocalDateTime modified;
}
