package com.voice.user.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageQuery;
import com.voice.common.text.AppClock;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.enums.HumanReviewStatus;
import com.voice.user.enums.MachineReviewStatus;
import com.voice.user.dao.MediaReviewRecordMapper;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.dataobject.MediaReviewRecordDO;
import com.voice.user.model.MediaReviewItem;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.MediaReviewService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 资源审核。机器初审写回结果，人工复审保持待处理。
 *
 * @author scx
 */
@Service
public class MediaReviewServiceImpl implements MediaReviewService {
    /** 用户库事务内执行人工审核。 */
    @Resource
    private HumanReviewBatch human;
    /** 提交后投递和定时补偿共用的机审队列。 */
    @Resource
    private MediaReviewCoordinator coordinator;
    /** 审核记录。 */
    @Resource
    private MediaReviewRecordMapper reviews;
    /** 图片资源。打开审核时改成审核中，按当前生效结论更新展示。 */
    @Resource
    private MediaResourceService resources;

    /**
     * 建立一条待机器初审的记录。资源和两道审核都先记成进行中，内容安全等事务提交后再调。
     */
    @Override
    public long open(MediaResourceDO resource) {
        resources.markReviewing(resource.getId(), ImageScene.parse(resource.getScene()));
        MediaReviewRecordDO row = new MediaReviewRecordDO();
        row.setResourceId(resource.getId());
        row.setScene(resource.getScene());
        row.setObjectKey(resource.getObjectKey());
        row.setMachineStatus(MachineReviewStatus.PENDING.name());
        row.setHumanStatus(HumanReviewStatus.PENDING.name());
        row.setCreated(AppClock.now());
        reviews.insert(row);
        return row.getId();
    }

    /**
     * 业务提交后投递机器初审，补偿由协调器统一处理。
     */
    @Override
    public void runMachine(List<Long> reviewIds) {
        coordinator.submitAfterCommit(reviewIds);
    }

    @Override
    public void retryDue() {
        coordinator.retryDue();
    }

    /**
     * 列出等待人工复审的记录。机器未完成也可以进。
     */
    @Override
    public OffsetPage<MediaReviewItem> pending(int page, int size) {
        int current = PageQuery.page(page);
        int limit = PageQuery.size(size);
        Page<MediaReviewItem> query = new Page<>(current, limit);
        // 用户表只用来取用户号，计数时仍保留关联，避免总数和本页对不上。
        query.setOptimizeJoinOfCountSql(false);
        Page<MediaReviewItem> result = reviews.listPending(query);
        return new OffsetPage<>(result.getRecords(), result.getTotal(), current, limit);
    }

    /**
     * 人工复审。所有机审状态都可以处理，人工一旦定案就不再接受变更。
     */
    @Override
    @org.springframework.transaction.annotation.Transactional(transactionManager = "userTransactionManager")
    public void decide(List<Long> ids, boolean passed, long reviewerId, String message) {
        // 保留批次事务边界，任一记录不可审时整批回滚。
        human.decide(ids, passed, reviewerId, message);
    }
}
