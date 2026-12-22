package com.voice.user.model;

import lombok.Data;
import com.voice.user.enums.ReportReasonType;

/**
 * 运营后台的举报分页条件。
 *
 * @author scx
 */
@Data
public class AdminReportQuery {
    /** 按举报人精确筛选。 */
    private String reporterUserId;
    /** 按原因精确筛选。 */
    private ReportReasonType reasonType;
    /** 页码，从1开始。 */
    private Integer page;
    /** 每页条数。 */
    private Integer size;
}
