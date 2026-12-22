package com.voice.user.service;

import com.voice.common.api.OffsetPage;
import com.voice.user.model.AdminReportQuery;
import com.voice.user.model.AdminReportView;
import com.voice.user.model.command.HandleReportCommand;
import com.voice.user.model.command.SubmitReportCommand;

/**
 * 用户举报和运营人工处理。
 *
 * @author scx
 */
public interface UserReportService {
    /** 保存举报并安排受理回执。 */
    void submit(SubmitReportCommand command);

    /** 仅运营端使用的分页查询。 */
    OffsetPage<AdminReportView> page(AdminReportQuery query);

    /** 按举报编号读取当时保存的快照和证据。 */
    AdminReportView detail(long id);

    /** 完成待处理的举报，不触发处罚或结果通知。 */
    void handle(HandleReportCommand command);
}
