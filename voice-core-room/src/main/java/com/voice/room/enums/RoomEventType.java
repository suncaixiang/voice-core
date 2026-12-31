package com.voice.room.enums;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 房间通知类型。枚举名是任务表和消息协议共用的事件编码。
 *
 * @author scx
 */
public enum RoomEventType {
    /** 房间公开资料发生变化。 */
    ROOM_INFO_CHANGED,
    /** 成员确认进入房间。 */
    ROOM_MEMBER_JOINED,
    /** 成员离开房间。 */
    ROOM_MEMBER_LEFT,
    /** 仅通知被踢出的原会话退出，并提示本房冷却时间。 */
    ROOM_KICKED,
    /** 任命管理员。 */
    ROOM_ADMIN_ADDED,
    /** 解除管理员。 */
    ROOM_ADMIN_REMOVED,
    /** 通知被拉黑用户退出原会话。 */
    ROOM_BLACKLISTED,
    /** 通知指定会话退出，不透露个人拉黑原因。 */
    ROOM_FORCED_LEAVE,
    /** 房间已解散。 */
    ROOM_DISSOLVED,
    /** 连接恢复后需要重新同步房间状态。 */
    ROOM_SYNC_REQUIRED;

    /** 订阅端按名称查找，避免为每条消息复制枚举数组。 */
    private static final Map<String, RoomEventType> BY_NAME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(RoomEventType::name, Function.identity()));

    /** 未识别的类型返回空，任务端保留待办，转发端仍可传递原帧。 */
    public static RoomEventType fromName(String name) {
        return name == null ? null : BY_NAME.get(name);
    }

    /** 同一角色变更在登记任务和实际发布时使用相同的事件编码。 */
    public static RoomEventType forRole(RoomRole role) {
        return role == RoomRole.ADMIN ? ROOM_ADMIN_ADDED : ROOM_ADMIN_REMOVED;
    }
}
