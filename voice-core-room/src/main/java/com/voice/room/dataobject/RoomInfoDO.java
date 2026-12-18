package com.voice.room.dataobject;

import lombok.EqualsAndHashCode;
import com.voice.common.bean.AbstractObject;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 语音房资料，对应 voice.room_info。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
@TableName("room_info")
public class RoomInfoDO extends AbstractObject {
    /** 内部房间 ID。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 对外 7 位房间号。 */
    private String roomNo;
    /** 房主 8 位用户号。 */
    private String ownerUserId;
    /** 房间名称。 */
    private String roomName;
    /** 封面对象键。 */
    private String coverKey;
    /** 简介。 */
    private String introduction;
    /** 公告。第一版不写。 */
    private String announcement;
    /** 背景图对象键。从图库抄来。 */
    private String backgroundKey;
    /** 国家 ISO alpha2。创建时抄房主，资料更新时同步。 */
    private String countryCode;
    /** 房间密码摘要，仅用于准入校验。 */
    @lombok.ToString.Exclude
    private String passwordHash;
    /** 每次更改密码后独立计数，并失效旧的待确认授权。 */
    private long passwordVersion;
    /** 准入方式。 */
    private String accessType;
    /** 麦位数。 */
    private Integer seatCount;
    /** 上麦方式。 */
    private String seatMode;
    /** 排麦批准方式。 */
    private String queueMode;
    /** ACTIVE 或 DISSOLVED。 */
    private String status;
    /** 解散时间。未解散为空。 */
    private LocalDateTime dissolvedAt;
    /** 创建时间。 */
    private LocalDateTime created;
    /** 更新时间。 */
    private LocalDateTime modified;
}
