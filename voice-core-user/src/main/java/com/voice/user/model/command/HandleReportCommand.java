package com.voice.user.model.command;

/**
 * 运营人员提交的举报处理操作。
 *
 * @author scx
 */
public record HandleReportCommand(
        /** 举报记录主键。 */
        long id,
        /** 后台会话确认的操作人。 */
        long handlerId,
        /** 内部处理备注。 */
        String remark) {
}
