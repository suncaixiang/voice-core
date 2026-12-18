package com.voice.user.service;

import com.voice.common.api.OffsetPage;
import com.voice.user.model.AdminFeedbackQuery;
import com.voice.user.model.AdminFeedbackView;
import com.voice.user.model.command.SubmitFeedbackCommand;

/**
 * 问题反馈提交和运营查看。图片、视频和反馈正文均不走审核。
 *
 * @author scx
 */
public interface UserFeedbackService {
    /** 校验附件是否存在，按提交顺序保存反馈。 */
    void submit(SubmitFeedbackCommand command);

    /** 运营后台按页查看已提交反馈。 */
    OffsetPage<AdminFeedbackView> page(AdminFeedbackQuery query);
}
