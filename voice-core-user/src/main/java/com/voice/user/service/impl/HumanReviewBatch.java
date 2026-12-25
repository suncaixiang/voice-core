package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.user.dao.MediaReviewRecordMapper;
import com.voice.user.dataobject.MediaReviewRecordDO;
import com.voice.user.enums.HumanReviewStatus;
import com.voice.user.model.MediaReviewDecision;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 人工审核先按主键锁齐整批，再按关联业务顺序回写。
 *
 * @author scx
 */
@Component
class HumanReviewBatch {
    /** 人工和机器备注长度。 */
    private static final int MESSAGE_LIMIT = 128;

    /** 审核记录。 */
    private final MediaReviewRecordMapper reviews;
    /** 审核结论分发。 */
    private final MediaReviewOutcomes outcomes;

    /** 人工批量决策与场景回写共用外层用户库事务。 */
    HumanReviewBatch(MediaReviewRecordMapper reviews, MediaReviewOutcomes outcomes) {
        this.reviews = reviews;
        this.outcomes = outcomes;
    }

    /** 单次人工审核上限。 */
    private static final int BATCH_LIMIT = 100;

    /** 调用方在业务库事务内处理整批人工审核。 */
    void decide(List<Long> ids, boolean passed, long reviewerId, String message) {
        if (ids == null || ids.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择图片");
        }
        if (ids.size() > BATCH_LIMIT) {
            throw new BizException(ErrorCode.BAD_REQUEST, "一次最多审核100张");
        }
        String note = MediaReviewPolicy.cut(message, MESSAGE_LIMIT);
        // 同一批里有一条不能审，就整批失败。已经写过的行由外层事务回滚。
        if (ids.stream().anyMatch(java.util.Objects::isNull)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "审核记录不正确");
        }
        for (MediaReviewRecordDO row : lockBatch(ids)) {
            decideOne(row, passed, reviewerId, note);
        }
    }

    /** 先按主键锁齐审核单，再按关联对象顺序分发，消除持有动态等审核单的锁环。 */
    private List<MediaReviewRecordDO> lockBatch(List<Long> ids) {
        var locked = new java.util.concurrent.ConcurrentHashMap<Long, MediaReviewRecordDO>();
        for (Long id : new java.util.TreeSet<>(ids)) {
            MediaReviewRecordDO row = reviews.lock(id);
            if (!MediaReviewPolicy.canDecide(row)) {
                throw new BizException(ErrorCode.BAD_REQUEST, "审核记录不正确");
            }
            locked.put(id, row);
        }
        if (locked.size() == 1) {
            return List.copyOf(locked.values());
        }
        List<Long> ordered = reviews.orderByTarget(locked.keySet());
        if (ordered.size() != locked.size() || !locked.keySet().equals(new java.util.HashSet<>(ordered))) {
            throw new BizException(ErrorCode.CONFLICT, "审核记录已变化");
        }
        return ordered.stream().map(locked::get).toList();
    }

    /** 只更新人工字段，机审领取编号及既有结论保持不变。 */
    private void decideOne(MediaReviewRecordDO row, boolean passed, long reviewerId, String note) {
        row.setHumanStatus((passed ? HumanReviewStatus.PASS : HumanReviewStatus.REJECT).name());
        row.setHumanReviewerId(reviewerId);
        row.setHumanMessage(note);
        row.setHumanAt(AppClock.now());
        if (reviews.decide(row) != 1) {
            throw new BizException(ErrorCode.CONFLICT, "审核记录已变化");
        }
        // 人工即使与机审一致，也要结束换图申请，之后机审仅留档。
        outcomes.apply(row, new MediaReviewDecision(row.getId(), row.getResourceId(), passed, row.getObjectKey(), reviewerId));
    }
}
