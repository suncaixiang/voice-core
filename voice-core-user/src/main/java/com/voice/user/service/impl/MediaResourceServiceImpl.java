package com.voice.user.service.impl;

import com.voice.user.dao.MediaReviewRecordMapper;
import com.voice.user.model.CoverReviewed;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.infrastructure.media.ImageScene;
import com.voice.infrastructure.media.MediaStorageService;
import com.voice.infrastructure.media.model.MediaUpload;
import com.voice.infrastructure.media.model.StoredObject;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.dao.MediaResourceMapper;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.service.MediaResourceService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 统一管理媒体上传、资源登记和审核状态。
 *
 * @author scx
 */
@Service
public class MediaResourceServiceImpl implements MediaResourceService {
    /** 房间封面状态变化时同步实际审核人。 */
    @jakarta.annotation.Resource
    private MediaReviewRecordMapper reviews;
    /** 资源审核状态变更由关联业务在同一事务内处理 */
    @jakarta.annotation.Resource
    private org.springframework.context.ApplicationEventPublisher events;
    /** 普通图片和反馈资源共用同一张表。 */
    @Resource
    private MediaResourceMapper resources;

    /** 负责识别文件类型并流式写入对象存储。 */
    @Resource
    private MediaStorageService storage;

    /** 按场景的审核规则确定初始状态。 */
    @Override
    public StoredObject upload(MediaUpload upload) {
        if (upload == null || upload.scene() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片场景不正确");
        }
        ImageScene scene = upload.scene();
        // 免审资源上传后即可展示，需审核的图片等业务提交时再建单。
        var status = scene.needsReview() ? MediaResourceStatus.UPLOADED : MediaResourceStatus.PASSED;
        return store(upload, status);
    }

    /** 平台头像只允许由注册流程转存，客户端不能指定直接发布。 */
    @Override
    public String importPlatformAvatar(byte[] content) {
        return store(new MediaUpload(ImageScene.AVATAR, content), MediaResourceStatus.PASSED).getObjectKey();
    }

    /** 文件写入成功后登记一次资源。存储失败时不留下无效的资源记录。 */
    private StoredObject store(MediaUpload upload, MediaResourceStatus status) {
        StoredObject stored = storage.uploadImage(upload);
        MediaResourceDO row = stored.clone(MediaResourceDO.class);
        // 场景和初始状态由服务端决定，类型与对象键以存储结果为准。
        row.setScene(upload.scene().name());
        row.setStatus(status.name());
        row.setByteSize((int) Math.min(upload.byteSize(), Integer.MAX_VALUE));
        row.setCreated(AppClock.now());
        resources.insert(row);
        return stored;
    }

    /**
     * 资料提交时独占领取上传资源。
     */
    @Override
    public void markReviewing(long resourceId, ImageScene scene) {
        // 历史免审资源也可能处于已上传状态，不能仅凭状态创建审核单。
        if (!scene.needsReview()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该场景无需审核");
        }
        // 调用方的查询与提交之间可能已有其他请求使用同一张图。
        if (resources.startReview(resourceId, scene.name()) != 1) {
            throw new BizException(ErrorCode.CONFLICT, "图片已提交审核");
        }
    }

    /**
     * 变更取消后，审核中的资源回到已上传。
     */
    @Override
    public void markUploaded(long resourceId) {
        // 调用方已锁定账号并取消申请，关联的机审结论不再用于展示。
        resources.releaseReview(resourceId);
    }

    /**
     * 按场景和对象键取资源。
     */
    @Override
    public MediaResourceDO find(ImageScene scene, String objectKey) {
        // 场景或对象键缺失时查不到资源，不必打库。
        if (scene == null || objectKey == null || objectKey.isBlank()) {
            return null;
        }
        return resources.findByKey(scene.name(), objectKey);
    }

    /**
     * 按场景和一批对象键取资源。空列表不查库。
     */
    @Override
    public List<MediaResourceDO> list(ImageScene scene, List<String> objectKeys) {
        // 空列表生成的 IN 查询没有意义，直接返回。
        if (scene == null || objectKeys == null || objectKeys.isEmpty()) {
            return List.of();
        }
        return resources.listByKeys(scene.name(), objectKeys);
    }

    /**
     * 按生效结论更新资源，人工可覆盖机审，重复结论不写库。
     */
    @Override
    public void complete(long resourceId, boolean passed) {
        MediaResourceDO row = lockReviewable(resourceId);
        String target = (passed ? MediaResourceStatus.PASSED : MediaResourceStatus.REJECTED).name();
        // 已经是目标状态时不再写，避免重复审核把时间戳改掉。
        if (target.equals(row.getStatus())) {
            return;
        }
        String previous = row.getStatus();
        if (resources.applyReview(resourceId, previous, target) != 1) {
            throw new BizException(ErrorCode.CONFLICT, "图片状态已变化");
        }
        row.setStatus(target);
        notifyCover(row, previous, target);
    }

    /** 人工可以更正机审结果，尚未绑定或状态异常的资源不能直接放行。 */
    private MediaResourceDO lockReviewable(long resourceId) {
        MediaResourceDO row = resources.lock(resourceId);
        if (row == null || !(MediaResourceStatus.REVIEWING.matches(row.getStatus())
                || MediaResourceStatus.PASSED.matches(row.getStatus())
                || MediaResourceStatus.REJECTED.matches(row.getStatus()))) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片资源不正确");
        }
        return row;
    }

    /** 关联房间在同一事务内同步审核结论。 */
    private void notifyCover(MediaResourceDO row, String previous, String target) {
        // 只有当前仍引用该资源的房间需要刷新封面。
        if (ImageScene.ROOM_COVER.name().equals(row.getScene())) {
            events.publishEvent(new CoverReviewed(row.getObjectKey(), previous, target, reviews.reviewer(row.getId())));
        }
    }
}
