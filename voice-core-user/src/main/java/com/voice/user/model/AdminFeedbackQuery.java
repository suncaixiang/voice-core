package com.voice.user.model;

import lombok.Data;

/**
 * 运营后台问题反馈的分页条件。
 *
 * @author scx
 */
@Data
public class AdminFeedbackQuery {
    /** 可选，按问题类型精确匹配。 */
    private String issueType;
    /** 页码，从 1 开始。 */
    private Integer page;
    /** 每页条数。 */
    private Integer size;
}
