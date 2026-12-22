package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.Texts;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.enums.ReportReasonType;
import com.voice.user.util.Nicknames;
import java.util.List;
import java.util.HashSet;

/**
 * 举报表单、业务编号及证据的校验规则。
 *
 * @author scx
 */
final class ReportRules {
    private ReportRules() {
    }

    /** 针对其他原因要求说明，按可见字符计数并保留正文中的换行。 */
    static String details(ReportReasonType reason, String raw) {
        String text = Texts.blankToNull(raw);
        if (reason == ReportReasonType.OTHER && text == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "选择其他原因时请填写补充描述");
        }
        if (text != null && Nicknames.graphemes(text) > 500) {
            throw new BizException(ErrorCode.BAD_REQUEST, "补充描述最多500个字符");
        }
        return text;
    }

    /** 证据与消息原图分开计数，先排除重复键和跨目录的引用。 */
    static List<String> evidence(List<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        if (keys.size() > 3 || new HashSet<>(keys).size() != keys.size()
                || keys.stream().anyMatch(key -> !ImageScene.REPORT.matches(key))) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请提交举报附件对象键，最多3个且不能重复");
        }
        return List.copyOf(keys);
    }

    /** 免审资源上传即为 PASSED，客户端选择的原图不能用视频代替。 */
    static void requireAvailable(MediaResourceDO file, String original) {
        if (!MediaResourceStatus.PASSED.matches(file.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "举报附件不可用");
        }
        if (file.getObjectKey().equals(original) && !file.getContentType().startsWith("image/")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "消息原图必须为图片");
        }
    }

    /** 房间号按七位字符串关联，保留前导零。 */
    static String roomNo(String value) {
        if (value == null || !value.matches("[0-9]{7}")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "房间号不正确");
        }
        return value;
    }

    /** 动态与评论使用正整数主键，不接受截断或溢出。 */
    static long contentId(String value) {
        if (value != null && value.matches("[0-9]{1,19}")) {
            try {
                long id = Long.parseLong(value);
                if (id > 0) {
                    return id;
                }
            } catch (NumberFormatException ignored) {
                // 超出长整型范围的编号与格式错误统一返回参数错误。
            }
        }
        throw new BizException(ErrorCode.BAD_REQUEST, "举报对象编号不正确");
    }
}
