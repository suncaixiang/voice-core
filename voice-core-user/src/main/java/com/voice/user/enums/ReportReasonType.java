package com.voice.user.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

/**
 * 举报原因及中英文文案。
 *
 * @author scx
 */
@Getter
@RequiredArgsConstructor
public enum ReportReasonType {
    /** 色情及不雅内容。 */
    SEXUAL_CONTENT("色情及不雅内容", "Sexual or Inappropriate Content"),
    /** 骚扰、辱骂及歧视。 */
    HARASSMENT("骚扰、辱骂及歧视", "Harassment, Abuse or Discrimination"),
    /** 暴力及威胁。 */
    VIOLENCE("暴力及威胁", "Violence or Threats"),
    /** 诈骗及欺诈。 */
    FRAUD("诈骗及欺诈", "Fraud or Scam"),
    /** 垃圾信息及广告。 */
    SPAM("垃圾信息及广告", "Spam or Advertising"),
    /** 冒充他人。 */
    IMPERSONATION("冒充他人", "Impersonation"),
    /** 冒充官方。 */
    OFFICIAL_IMPERSONATION("冒充官方", "Impersonating the Platform or Official Staff"),
    /** 侵犯隐私。 */
    PRIVACY_VIOLATION("侵犯隐私", "Privacy Violation"),
    /** 未成年人安全问题。 */
    CHILD_SAFETY("未成年人安全问题", "Child Safety Concerns"),
    /** 其他。 */
    OTHER("其他", "Other");

    /** 中文名称。 */
    private final String label;
    /** 英文名称。 */
    private final String english;

    /** 仅接受协议定义的编码，未知值按参数错误处理。 */
    public static ReportReasonType parse(String value) {
        for (ReportReasonType item : values()) {
            if (item.name().equals(value)) {
                return item;
            }
        }
        throw new BizException(ErrorCode.BAD_REQUEST, "请选择正确的举报原因");
    }
}
