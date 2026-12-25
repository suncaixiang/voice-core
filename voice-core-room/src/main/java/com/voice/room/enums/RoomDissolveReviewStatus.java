package com.voice.room.enums;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 房间解散申请状态，保留人工审核、自动通过和后台直接解散的区别。
 *
 * @author scx
 */
@Getter
@RequiredArgsConstructor
public enum RoomDissolveReviewStatus {
    /** 等待人工审核。 */
    PENDING("待审核", null),
    /** 人工同意解散。 */
    APPROVED("审核通过", null),
    /** 人工拒绝本次申请，房主可重新提交。 */
    REJECTED("审核拒绝", null),
    /** 到期仍未处理，系统自动解散。 */
    AUTO_APPROVED("自动通过", "申请超过48小时未处理，系统自动解散"),
    /** 运营通过房间管理直接解散，同步结束待审申请。 */
    ADMIN_DISSOLVED("后台直接解散", "运营后台直接解散房间"),
    /** 注销不等待人工审核，也无需到达申请截止时间。 */
    OWNER_CANCELLED("房主注销", "房主注销账号，系统自动解散房间");

    /** 后台列表展示名称。 */
    private final String label;
    /** 非人工审核路径由服务端填写的处理说明。 */
    private final String systemRemark;

    /** 运营只能选择通过或拒绝，返回对应的房间审计操作。 */
    public RoomOperationType manualOperation() {
        return switch (this) {
            case APPROVED -> RoomOperationType.DISSOLVE_APPROVE;
            case REJECTED -> RoomOperationType.DISSOLVE_REJECT;
            case PENDING, AUTO_APPROVED, ADMIN_DISSOLVED, OWNER_CANCELLED ->
                    throw new BizException(ErrorCode.BAD_REQUEST, "审核结果只能为通过或拒绝");
        };
    }

    /** 列表筛选和审核入参均使用协议编码，人工可执行的操作在业务层限定。 */
    public static RoomDissolveReviewStatus parse(String value) {
        for (var status : values()) {
            if (status.name().equals(value)) {
                return status;
            }
        }
        throw new BizException(ErrorCode.BAD_REQUEST, "解散申请审核状态不正确");
    }
}
