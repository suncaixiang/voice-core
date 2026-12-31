package com.voice.room.enums;


/**
 * 房间操作分类。
 *
 * @author scx
 */
public enum RoomOperationType {
    /** 创建。 */
    CREATE,
    /** 修改资料。 */
    UPDATE_INFO,
    /** 修改背景。 */
    UPDATE_BACKGROUND,
    /** 设置密码。 */
    SET_PASSWORD,
    /** 修改密码。 */
    CHANGE_PASSWORD,
    /** 清除密码。 */
    REMOVE_PASSWORD,
    /** 调整麦位。 */
    UPDATE_SEAT_COUNT,
    /** 切换上麦模式。 */
    UPDATE_SEAT_MODE,
    /** 切换排麦模式。 */
    UPDATE_QUEUE_MODE,
    /** 任命管理员。 */
    ADD_ADMIN,
    /** 解除管理员。 */
    REMOVE_ADMIN,
    /** 踢出在线成员，保留原有房间角色。 */
    KICK,
    /** 拉黑。 */
    ADD_BLACKLIST,
    /** 解除拉黑。 */
    REMOVE_BLACKLIST,
    /** 同步国家。 */
    UPDATE_COUNTRY,
    /** 封面审核。 */
    COVER_REVIEW,
    /** 房主申请解散。 */
    DISSOLVE_APPLY,
    /** 人工审核通过或到期自动通过。 */
    DISSOLVE_APPROVE,
    /** 运营拒绝解散申请。 */
    DISSOLVE_REJECT,
    /** 解散。 */
    DISSOLVE;
}
