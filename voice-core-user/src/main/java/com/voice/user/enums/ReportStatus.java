package com.voice.user.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 举报处理状态。
 *
 * @author scx
 */
@Getter
@RequiredArgsConstructor
public enum ReportStatus {
    /** 待处理。 */
    PENDING("待处理"),
    /** 已完成。 */
    COMPLETED("已完成");

    /** 中文名称。 */
    private final String label;
}
