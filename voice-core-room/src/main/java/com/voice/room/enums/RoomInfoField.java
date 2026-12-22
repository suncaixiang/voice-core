package com.voice.room.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 允许向房间成员推送的资料字段。封面仅公开审核后的展示地址。
 *
 * @author scx
 */
@Getter
@RequiredArgsConstructor
public enum RoomInfoField {
    /** 房间名称。 */
    ROOM_NAME("roomName"),
    /** 简介。 */
    INTRODUCTION("introduction"),
    /** 公告。 */
    ANNOUNCEMENT("announcement"),
    /** 当前允许展示的封面地址。 */
    COVER_URL("coverUrl"),
    /** 背景图对象键。 */
    BACKGROUND_KEY("backgroundKey"),
    /** 背景图地址。 */
    BACKGROUND_URL("backgroundUrl"),
    /** 房主所属国家。 */
    COUNTRY_CODE("countryCode"),
    /** 麦位数量。 */
    SEAT_COUNT("seatCount"),
    /** 上麦方式。 */
    SEAT_MODE("seatMode"),
    /** 排麦方式。 */
    QUEUE_MODE("queueMode"),
    /** 准入方式，不包含密码。 */
    ACCESS_TYPE("accessType");

    /** 任务记录、变更列表和公开 JSON 使用相同的字段名。 */
    private final String field;

    /** 按协议字段名读取历史待办，重复定义在初始化时即报错。 */
    private static final Map<String, RoomInfoField> BY_FIELD = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(RoomInfoField::getField, Function.identity()));

    /** 未知字段不能作为 JSON 键直接转发，交由原有补偿机制保留整条任务。 */
    public static RoomInfoField fromField(String name) {
        RoomInfoField result = BY_FIELD.get(name);
        if (result == null) {
            throw new IllegalArgumentException("不支持的房间通知字段");
        }
        return result;
    }
}
