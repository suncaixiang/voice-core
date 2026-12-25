package com.voice.room.model.command;

import com.voice.room.enums.RoomDissolveReviewStatus;

/**
 * 运营人员对指定解散申请作出的审核决定。
 *
 * @author scx
 */
public record RoomDissolveReviewCommand(
        /** 申请编号。 */
        long id,
        /** 人工审核结果。 */
        RoomDissolveReviewStatus reviewStatus,
        /** 后台登录账号主键。 */
        long reviewerId,
        /** 运营处理备注。 */
        String reviewRemark) {
}
