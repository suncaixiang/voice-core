package com.voice.user.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageQuery;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.JsonUtils;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dao.UserFeedbackMapper;
import com.voice.user.dataobject.UserFeedbackDO;
import com.voice.user.enums.FeedbackIssueType;
import com.voice.user.model.AdminFeedbackQuery;
import com.voice.user.model.AdminFeedbackView;
import com.voice.user.model.command.SubmitFeedbackCommand;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.UserFeedbackService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 校验反馈内容及附件是否存在，按提交顺序保存附件对象键。
 *
 * @author scx
 */
@Service
public class UserFeedbackServiceImpl implements UserFeedbackService {
    /** 反馈主表。 */
    @Resource
    private UserFeedbackMapper feedback;
    /** 按场景批量查询附件。 */
    @Resource
    private MediaResourceService resources;
    /** 使用统一的 JSON 配置读写对象键数组。 */
    @Resource
    private ObjectMapper json;

    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void submit(SubmitFeedbackCommand command) {
        UserFeedbackDO row = FeedbackRules.feedback(command);
        // 由已校验的问题类型决定附件场景，避免用户登录后丢失登录问题附件。
        FeedbackIssueType type = FeedbackIssueType.valueOf(row.getIssueType());
        ImageScene scene = type == FeedbackIssueType.LOGIN_REGISTRATION ? ImageScene.LOGIN_FEEDBACK : ImageScene.FEEDBACK;
        List<String> keys = FeedbackRules.objectKeys(scene, command.getObjectKeys());
        // 请求已去重，资源表对象键唯一，按场景匹配数量即可确认附件全部存在。
        if (resources.list(scene, keys).size() != keys.size()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "反馈附件不存在");
        }
        row.setAttachmentKeys(JsonUtils.write(json, keys));
        feedback.insert(row);
    }

    @Override
    public OffsetPage<AdminFeedbackView> page(AdminFeedbackQuery query) {
        // 仅校验可选的问题类型，留空时按提交顺序查询全部反馈。
        String issueType = FeedbackIssueType.parse(query.getIssueType(), false);
        int page = PageQuery.page(query.getPage());
        int size = Math.min(PageQuery.size(query.getSize()), 100);
        var result = feedback.page(new Page<>(page, size), issueType);
        var items = result.getRecords().stream().map(this::view).toList();
        return new OffsetPage<>(items, result.getTotal(), page, size);
    }

    /** 按提交时保存的顺序返回附件对象键，兼容旧版纯文字反馈。 */
    private AdminFeedbackView view(UserFeedbackDO row) {
        var item = row.clone(AdminFeedbackView.class);
        // 提交时已校验附件，列表直接读取反馈表中的有序数组。
        String keys = row.getAttachmentKeys();
        item.setObjectKeys(keys == null ? List.of() : List.of(JsonUtils.readRequired(json, keys, String[].class)));
        return item;
    }
}
