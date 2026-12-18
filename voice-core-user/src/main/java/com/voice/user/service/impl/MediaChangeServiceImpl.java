package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.config.service.UserSettingService;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.MediaChangeStatus;
import com.voice.user.dao.MediaChangeRequestMapper;
import com.voice.user.dataobject.MediaChangeRequestDO;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.model.MediaReviewDecision;
import com.voice.user.service.MediaChangeService;
import com.voice.user.service.MediaResourceService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

/**
 * App 用户更换头像或背景图。
 *
 * @author scx
 */
@Service
public class MediaChangeServiceImpl implements MediaChangeService {
    /** 资料变更记录。 */
    @Resource
    private MediaChangeRequestMapper changes;
    /** 本次申请绑定的图片资源。 */
    @Resource
    private MediaResourceService resources;
    /** 用户账号。通过后写新图，拒绝后写成默认图。 */
    @Resource
    private UserAccountMapper accounts;
    /** 默认头像和默认背景图。 */
    @Resource
    private UserSettingService userSettings;

    /**
     * 同一申请重复提交时保留原审核单。
     */
    @Override
    public String submittedKey(String userId, ImageScene scene, String publishedKey) {
        MediaChangeRequestDO open = changes.findReviewing(userId, scene.name());
        // 对比提交键而非默认图，避免保存其他资料时重复打开审核。
        if (open != null) {
            return open.getObjectKey();
        }
        return publishedKey;
    }

    /**
     * 提交一次换图，并取消同一场景里还没完成的旧申请。
     */
    @Override
    public MediaChangeRequestDO submit(String userId, ImageScene scene, MediaResourceDO resource,
                                String previousKey, long reviewId) {
        cancelOpen(userId, scene);
        MediaChangeRequestDO row = new MediaChangeRequestDO();
        row.setUserId(userId);
        row.setScene(scene.name());
        row.setResourceId(resource.getId());
        row.setReviewId(reviewId);
        row.setObjectKey(resource.getObjectKey());
        row.setPreviousKey(previousKey);
        row.setStatus(MediaChangeStatus.REVIEWING.name());
        row.setCreated(AppClock.now());
        row.setModified(AppClock.now());
        changes.insert(row);
        return row;
    }

    /**
     * 取消尚未完成的换图。已公开的键由调用方处理。
     */
    @Override
    public void cancelOpen(String userId, ImageScene scene) {
        // 同一场景可能有多条未完成申请，都要取消，否则旧图还会盖住新图。
        for (MediaChangeRequestDO open : changes.listReviewing(userId, scene.name())) {
            open.setStatus(MediaChangeStatus.CANCELLED.name());
            open.setModified(AppClock.now());
            changes.updateById(open);
            resources.markUploaded(open.getResourceId());
        }
    }

    /** 审核和换图共用账号锁。取消的申请只保留机审记录，后台过期操作整批回滚。 */
    @Override
    public void complete(MediaReviewDecision decision) {
        // 先锁账号，再读取当前申请。等待用户提交新图期间，旧申请可能已被取消。
        String userId = changes.findUserId(decision.reviewId());
        UserAccountDO account = userId == null ? null : accounts.lockImages(userId);
        MediaChangeRequestDO row = changes.lockReviewing(decision.reviewId(), decision.resourceId());
        if (!isCurrent(row, account, decision)) {
            return;
        }
        // 通过和拒绝都立即生效，人工未定案时保留申请供后续复核或换图取消。
        resources.complete(decision.resourceId(), decision.passed());
        publish(account, row, decision.passed());
        if (decision.human()) {
            row.setStatus(decision.passed() ? MediaChangeStatus.PASSED.name() : MediaChangeStatus.REJECTED.name());
            row.setModified(AppClock.now());
            changes.updateById(row);
        }
    }

    /** 失效的机审结果保留在审核单，失效的人工请求必须反馈给操作人。 */
    private static boolean isCurrent(MediaChangeRequestDO row, UserAccountDO account, MediaReviewDecision decision) {
        if (row == null) {
            if (decision.human()) {
                throw new BizException(ErrorCode.CONFLICT, "换图申请已失效");
            }
            return false;
        }
        // 有效申请必须能定位原账号，避免状态已改而公开键未变。
        if (account == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "用户不存在");
        }
        return true;
    }

    /** 只更新对应图片列，未配置默认图时显式清空，避免旧图继续展示。 */
    private void publish(UserAccountDO account, MediaChangeRequestDO row, boolean passed) {
        ImageScene scene = ImageScene.parse(row.getScene());
        String key = passed ? row.getObjectKey() : userSettings.defaultImage(scene, account.getGender());
        // 人工确认机审的同一结论时，无需重复改账号。
        if (scene == ImageScene.AVATAR) {
            if (!java.util.Objects.equals(key, account.getAvatarKey())) {
                accounts.updateAvatarKey(account.getId(), key);
            }
        } else if (scene == ImageScene.BACKGROUND) {
            if (!java.util.Objects.equals(key, account.getBackgroundKey())) {
                accounts.updateBackgroundKey(account.getId(), key);
            }
        } else {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片场景不正确");
        }
    }
}
