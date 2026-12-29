package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.Texts;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dataobject.UserFeedbackDO;
import com.voice.user.enums.FeedbackIssueType;
import com.voice.user.model.command.SubmitFeedbackCommand;
import com.voice.user.util.Nicknames;

import java.util.HashSet;
import java.util.List;

/**
 * 反馈内容与附件场景校验，游客账号与正式账号使用相同规则。
 *
 * @author scx
 */
final class FeedbackRules {
    /** 每条反馈按图片、视频合计计数。 */
    private static final int MAX_FILES = 3;
    /** 问题描述按可见字符计数的上限。 */
    private static final int MAX_DESCRIPTION = 500;

    private FeedbackRules() {
    }

    /** 未登录反馈不绑定用户号，已登录必须使用合法的业务号。 */
    private static String userId(String userId) {
        if (userId != null && !userId.matches("[0-9]{8}")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "用户号不正确");
        }
        return userId;
    }

    /** 描述按可见字符计数，反馈原文直接交运营查看。 */
    static UserFeedbackDO feedback(SubmitFeedbackCommand command) {
        String text = command == null ? null : Texts.blankToNull(command.getDescription());
        // 描述按字素计数，组合表情算一个可见字符。
        if (text == null || Nicknames.graphemes(text) > MAX_DESCRIPTION) {
            throw new BizException(ErrorCode.BAD_REQUEST, "问题描述必填且最多500个字符");
        }
        // WhatsApp 保留前导零，不添加手机号长度、地区或区号要求。
        String number = command.getWhatsapp();
        if (number != null && !number.matches("[0-9]*")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "WhatsApp只能包含数字");
        }
        UserFeedbackDO row = command.clone(UserFeedbackDO.class);
        row.setUserId(userId(command.getUserId()));
        row.setIssueType(FeedbackIssueType.forSubmission(command.getIssueType(), row.getUserId()));
        row.setDescription(text);
        row.setWhatsapp(Texts.blankToNull(number));
        return row;
    }

    /** 仅提交时限制总数，按用户排列顺序保留反馈场景的对象键。 */
    static List<String> objectKeys(ImageScene scene, List<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        // 场景校验同时拒绝外部地址、其他业务目录和非法路径。
        if (keys.size() > MAX_FILES || new HashSet<>(keys).size() != keys.size()
                || keys.stream().anyMatch(key -> !scene.matches(key))) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请提交反馈附件的对象键，最多3个且不能重复");
        }
        return List.copyOf(keys);
    }
}
