package com.voice.user.enums;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.Texts;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * App 提交和后台筛选共用的问题类型。
 *
 * @author scx
 */
@Getter
@RequiredArgsConstructor
public enum FeedbackIssueType {
    /** 登录与注册。 */
    LOGIN_REGISTRATION("Login & Registration", "登录与注册"),
    /** 语音房。 */
    VOICE_ROOM("Voice Room", "语音房"),
    /** 聊天。 */
    CHAT("Chat", "聊天"),
    /** 充值。 */
    RECHARGE("Recharge", "充值"),
    /** 账号安全。 */
    SECURITY("Security", "账号安全"),
    /** 使用体验。 */
    USER_EXPERIENCE("User Experience", "使用体验"),
    /** 卡顿或闪退。 */
    LAG_CRASH("Lag/App Crashes", "卡顿或闪退"),
    /** 意见建议。 */
    SUGGESTIONS("Suggestions", "意见建议");

    /** App 默认英文文案。 */
    private final String appLabel;
    /** 运营后台中文文案。 */
    private final String adminLabel;

    /** 类型列表按登录状态展示，登录与注册问题也可以携带有效凭证提交。 */
    public boolean availableFor(boolean loggedIn) {
        return loggedIn ? this != LOGIN_REGISTRATION : this == LOGIN_REGISTRATION;
    }

    /** 登录与注册问题允许省略凭证，其他问题始终需要登录。 */
    public static String forSubmission(String raw, String userId) {
        String type = parse(raw, true);
        // 登录问题可在用户恢复登录后继续提交，保留本次认证的用户号。
        if (userId == null && !LOGIN_REGISTRATION.name().equals(type)) {
            throw new BizException(ErrorCode.TOKEN_MISSING);
        }
        return type;
    }

    /** 后台筛选可以留空，提交时必须使用可识别的代码。 */
    public static String parse(String raw, boolean required) {
        String code = Texts.blankToNull(raw);
        if (code == null && !required) {
            return null;
        }
        for (FeedbackIssueType type : values()) {
            if (type.name().equals(code)) {
                return code;
            }
        }
        throw new BizException(ErrorCode.BAD_REQUEST, "请选择问题类型");
    }
}
