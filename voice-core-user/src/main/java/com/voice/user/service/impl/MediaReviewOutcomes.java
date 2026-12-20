package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dataobject.MediaReviewRecordDO;
import com.voice.user.model.MediaReviewDecision;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 校验审核处理器的场景覆盖，并将审核结论交给对应的业务。
 *
 * @author scx
 */
@Component
class MediaReviewOutcomes {
    /** 已校验场景完整性的只读注册表。 */
    private final Map<ImageScene, MediaReviewHandler> outcomes;

    /** App 和后台使用同一组场景处理器。 */
    MediaReviewOutcomes(List<MediaReviewHandler> handlers) {
        outcomes = MediaReviewHandler.index(handlers);
    }

    /** 未注册场景禁止默认走换图流程。 */
    void apply(MediaReviewRecordDO row, MediaReviewDecision decision) {
        var handler = outcomes.get(ImageScene.parse(row.getScene()));
        if (handler == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不支持的审核场景");
        }
        handler.complete(decision);
    }
}
