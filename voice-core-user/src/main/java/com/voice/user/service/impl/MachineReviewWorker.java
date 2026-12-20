package com.voice.user.service.impl;

import com.voice.common.text.AppClock;
import com.voice.infrastructure.contentsecurity.ContentSecurityService;
import com.voice.infrastructure.contentsecurity.enums.ModerationStatus;
import com.voice.infrastructure.contentsecurity.model.ImageModerationResult;
import com.voice.infrastructure.media.MediaStorageService;
import com.voice.user.dao.MediaReviewRecordMapper;
import com.voice.user.dataobject.MediaReviewRecordDO;
import com.voice.user.enums.MachineReviewStatus;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/**
 * 领取机审任务，在外部审核结束后使用独立事务确认本次结果。
 *
 * @author scx
 */
@Component
class MachineReviewWorker {
    /** 失败只记录审核编号及异常类型。 */
    private static final Logger LOG = LoggerFactory.getLogger(MachineReviewWorker.class);

    /** 人工和机器备注长度。 */
    private static final int MESSAGE_LIMIT = 128;

    /** 审核记录。 */
    private final MediaReviewRecordMapper reviews;
    /** 审核结论分发。 */
    private final MediaReviewOutcomes outcomes;

    /** 机审完成后通过场景处理器同步业务结果。 */
    MachineReviewWorker(MediaReviewRecordMapper reviews, MediaReviewOutcomes outcomes) {
        this.reviews = reviews;
        this.outcomes = outcomes;
    }

    /** 机器标签列长度。 */
    private static final int LABEL_LIMIT = 255;

    /** 风险级别列长度。 */
    private static final int RISK_LIMIT = 32;

    /** 后台有两个数据源，机审写回必须使用业务库事务。 */
    @Resource
    private PlatformTransactionManager userTransactionManager;

    /** 阿里云图片审核。只在机器初审时调用。 */
    @Resource
    private ContentSecurityService security;

    /** 用对象键拼公开地址，交给内容安全拉取图片。 */
    @Resource
    private MediaStorageService storage;

    /**
     * 给一条还没有机器结论的记录做初审。失败只留在这一条上，不打断其他记录，也不回滚已经保存的资料。
     */
    void reviewOne(long id) {
        String token = UUID.randomUUID().toString();
        if (reviews.claim(id, token, AppClock.now()) != 1) {
            return;
        }
        try {
            // 外部请求不占行锁。返回后重新读取人工结论，不能使用调用前的快照。
            MediaReviewRecordDO source = reviews.selectById(id);
            ImageModerationResult result = security.moderateImage(storage.publicUrl(source.getObjectKey()), "r" + id);
            if (machineStatus(result.getStatus()) == MachineReviewStatus.UNAVAILABLE) {
                reviews.retry(id, token, AppClock.now());
                return;
            }
            TransactionTemplate tx = new TransactionTemplate(userTransactionManager);
            tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            tx.executeWithoutResult(ignored -> finish(id, token, result));
        } catch (RuntimeException ex) {
            LOG.warn("机审失败，按领取编号重试 reviewId={}", id);
            reviews.retry(id, token, AppClock.now());
        }
    }

    /** 审核记录和对应资源在同一事务中完成。 */
    void finish(long id, String token, ImageModerationResult result) {
        MediaReviewRecordDO row = reviews.lock(id);
        if (row == null || !MachineReviewStatus.PENDING.matches(row.getMachineStatus())) {
            return;
        }
        MachineReviewStatus status = machineStatus(result.getStatus());
        row.setMachineStatus(status.name());
        row.setMachineRiskLevel(MediaReviewPolicy.cut(result.getRiskLevel(), RISK_LIMIT));
        row.setMachineLabels(MediaReviewPolicy.cut(String.join(",", result.getLabels()), LABEL_LIMIT));
        row.setMachineMessage(MediaReviewPolicy.cut(result.getMessage(), MESSAGE_LIMIT));
        row.setMachineAt(AppClock.now());
        // 领取编号失效时不能分发。先落机器字段，再根据行锁内读到的人工结论决定是否更新展示。
        if (reviews.finish(row, token) == 1) {
            MediaReviewPolicy.machine(row).ifPresent(decision -> outcomes.apply(row, decision));
        }
    }

    /**
     * 内容安全的结论对应机器初审状态。没有结论时按不可用处理，不能当成通过。
     */
    private static MachineReviewStatus machineStatus(ModerationStatus status) {
        // 没有结论不能当成通过，否则未审完的图会公开。
        if (status == null) {
            return MachineReviewStatus.UNAVAILABLE;
        }
        return switch (status) {
            case PASS -> MachineReviewStatus.PASS;
            case REJECT -> MachineReviewStatus.REJECT;
            case UNAVAILABLE -> MachineReviewStatus.UNAVAILABLE;
        };
    }
}
