package com.voice.room.model;

import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 房间展示。客户端按审核结果展示原图或默认封面，后台按库存原样返回。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class RoomView extends AbstractObject {
    /** 对外 7 位房间号。 */
    private String roomNo;
    /** 房主 8 位用户号。 */
    private String ownerUserId;
    /** 房间名称。 */
    private String roomName;
    /** 封面对象键。客户端未通过时使用默认封面，未配置时为空。 */
    private String coverKey;
    /** 详情返回的封面键，隐藏无权访问的原图。 */
    private String detailCoverKey;
    /** 背景图对象键。空表示客户端用默认图。 */
    private String backgroundKey;
    /** 客户端房间卡片的已确认在房人数。 */
    private long onlineCount;
    /** 按进房顺序返回的公开头像对象键，最多九张，供客户端轮播。 */
    private List<String> onlineAvatarKeys = List.of();
    /** 简介。 */
    private String introduction;
    /** 房间公告，可空，最多三百字符。 */
    private String announcement;
    /** 国家 ISO alpha2。 */
    private String countryCode;
    /** 房间所属国家的国旗对象键。国家停用或缺图时为空。 */
    private String countryFlagKey;
    /** 准入方式。 */
    private String accessType;
    /** 麦位数。 */
    private Integer seatCount;
    /** 自由上麦或排麦。 */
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
