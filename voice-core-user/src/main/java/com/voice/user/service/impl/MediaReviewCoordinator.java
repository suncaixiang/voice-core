package com.voice.user.service.impl;

import com.voice.common.transaction.AfterCommit;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.infrastructure.contentsecurity.ContentSecurityService;
import com.voice.infrastructure.contentsecurity.enums.ModerationStatus;
import com.voice.infrastructure.contentsecurity.model.ImageModerationResult;
import com.voice.infrastructure.media.ImageScene;
import com.voice.infrastructure.media.MediaStorageService;
import com.voice.user.enums.HumanReviewStatus;
import com.voice.user.model.MediaReviewDecision;
import com.voice.user.enums.MachineReviewStatus;
import com.voice.user.dao.MediaReviewRecordMapper;
import com.voice.user.dataobject.MediaReviewRecordDO;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * 统一审核任务提交、领取、机审与人工决策，只有有效状态转换才能分发结果。
 *
 * @author scx
 */
@org.springframework.stereotype.Component
public class MediaReviewCoordinator {
    /** 失败只记录审核编号及异常类型。 */
    private static final Logger LOG = LoggerFactory.getLogger(MediaReviewCoordinator.class);
    /** 机器标签列长度。 */
    private static final int LABEL_LIMIT = 255;
    /** 人工和机器备注长度。 */
    private static final int MESSAGE_LIMIT = 128;
    /** 风险级别列长度。 */
    private static final int RISK_LIMIT = 32;
    /** 单次人工审核上限。 */
    private static final int BATCH_LIMIT = 100;

    /** 后台有两个数据源，机审写回必须使用业务库事务。 */
    @Resource
    private PlatformTransactionManager userTransactionManager;
    /** 提交后只投递本机任务，待办记录由数据库保底。 */
    @Resource(name = "applicationTaskExecutor")
    private TaskExecutor worker;
    /** 已校验场景完整性的只读注册表。 */
    private final Map<ImageScene, MediaReviewHandler> outcomes;
    /** 审核记录。 */
    @Resource
    private MediaReviewRecordMapper reviews;
    /** 阿里云图片审核。只在机器初审时调用。 */
    @Resource
    private ContentSecurityService security;
    /** 用对象键拼公开地址，交给内容安全拉取图片。 */
    @Resource
    private MediaStorageService storage;

    /** App 扫描和后台显式导入使用同一组场景处理器。 */
    public MediaReviewCoordinator(List<MediaReviewHandler> handlers) {
        outcomes = MediaReviewHandler.index(handlers);
    }

    /** 先复制有效编号，避免提交前调用方修改原始列表。 */
    void submitAfterCommit(List<Long> reviewIds) {
        if (reviewIds == null || reviewIds.isEmpty()) {
            return;
        }
        List<Long> pending = reviewIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        // 待办已在业务事务落库。执行器不可用时交给调度器，不能影响已提交结果。
        AfterCommit.recoverable(() -> submit(pending),
                ex -> LOG.warn("机审投递等待补偿 type={}", ex.getClass().getSimpleName()));
    }

    /** 只投递到期记录，最终执行权由数据库领取结果决定。 */
    void retryDue() {
        submit(reviews.due(AppClock.now()));
    }

    /** 队列已满时停止本批，剩余记录仍可重新领取。 */
    private void submit(List<Long> reviewIds) {
        for (Long id : reviewIds) {
            try {
                worker.execute(() -> reviewOne(id));
            } catch (org.springframework.core.task.TaskRejectedException ex) {
                LOG.warn("机审队列已满，等待定时领取 reviewId={}", id);
                return;
            }
        }
    }

    /** 调用方在业务库事务内处理整批人工审核。 */
    void decide(List<Long> ids, boolean passed, long reviewerId, String message) {
        if (ids == null || ids.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择图片");
        }
        if (ids.size() > BATCH_LIMIT) {
            throw new BizException(ErrorCode.BAD_REQUEST, "一次最多审核100张");
        }
        String note = cut(message, MESSAGE_LIMIT);
        // 同一批里有一条不能审，就整批失败。已经写过的行由外层事务回滚。
        if (ids.stream().anyMatch(java.util.Objects::isNull)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "审核记录不正确");
        }
        // 多条审核按固定主键顺序持锁，避免交叉批次锁顺序相反。
        for (Long id : new java.util.TreeSet<>(ids)) {
            decideOne(id, passed, reviewerId, note);
        }
    }

    /** 行锁内判定人工审核资格并同步更新关联资源。 */
    private void decideOne(long id, boolean passed, long reviewerId, String note) {
        MediaReviewRecordDO row = reviews.lock(id);
        if (!MediaReviewPolicy.canDecide(row)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "审核记录不正确");
        }
        row.setHumanStatus((passed ? HumanReviewStatus.PASS : HumanReviewStatus.REJECT).name());
        row.setHumanReviewerId(reviewerId);
        row.setHumanMessage(note);
        row.setHumanAt(AppClock.now());
        row.setModified(AppClock.now());
        if (reviews.decide(row) != 1) {
            throw new BizException(ErrorCode.CONFLICT, "审核记录已变化");
        }
        // 人工即使与机审一致，也要结束换图申请，之后机审仅留档。
        applyOutcome(row, new MediaReviewDecision(id, row.getResourceId(), passed, true));
    }

    /**
     * 给一条还没有机器结论的记录做初审。失败只留在这一条上，不打断其他记录，也不回滚已经保存的资料。
     */
    private void reviewOne(long id) {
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
        row.setMachineRiskLevel(cut(result.getRiskLevel(), RISK_LIMIT));
        row.setMachineLabels(cut(String.join(",", result.getLabels()), LABEL_LIMIT));
        row.setMachineMessage(cut(result.getMessage(), MESSAGE_LIMIT));
        row.setMachineAt(AppClock.now());
        // 领取编号失效时不能分发。先落机器字段，再根据行锁内读到的人工结论决定是否更新展示。
        if (reviews.finish(row, token) == 1) {
            MediaReviewPolicy.machine(row).ifPresent(decision -> applyOutcome(row, decision));
        }
    }

    /** 未注册场景禁止默认走换图流程。 */
    private void applyOutcome(MediaReviewRecordDO row, MediaReviewDecision decision) {
        var handler = outcomes.get(ImageScene.parse(row.getScene()));
        if (handler == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不支持的审核场景");
        }
        handler.complete(decision);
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

    /**
     * 截断后写入有长度限制的列。空白记成空。
     */
    private static String cut(String value, int limit) {
        // 空白不写进有长度限制的列，避免空串和 null 两种空值。
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.strip();
        // 列有长度上限，超长截断，不能让一条过长说明写失败整条审核。
        return text.length() <= limit ? text : text.substring(0, limit);
    }
}
