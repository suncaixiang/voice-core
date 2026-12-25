package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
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
    /** 账号图片列只保存公开键，拒绝时清空，默认图在查询时选取。 */
    @Resource
    private UserAccountMapper accounts;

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
        retireSuperseded(userId, scene, previousKey);
        var row = MediaChangeRequestDO.pending(userId, scene, resource, previousKey, reviewId);
        changes.insert(row);
        return row;
    }

    /**
     * 取消尚未完成的换图。已公开的键由调用方处理。
     */
    @Override
    public void cancelOpen(String userId, ImageScene scene) {
        retireSuperseded(userId, scene, null);
        Long latest = changes.latestId(userId, scene.name());
        if (latest != null) {
            changes.clearFinished(latest);
        }
    }

    /** 已公开的机审通过图仍可能被人工撤回。只释放未形成审核结论的旧资源。 */
    private void retireSuperseded(String userId, ImageScene scene, String retainedKey) {
        for (MediaChangeRequestDO open : changes.listReviewing(userId, scene.name())) {
            if (retainedKey != null && retainedKey.equals(open.getObjectKey())) {
                continue;
            }
            open.setStatus(MediaChangeStatus.CANCELLED.name());
            changes.finish(open);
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
        ImageScene scene = ImageScene.parse(row.getScene());
        // 新图审核中，上一张公开图仍可被人工撤销，但不能把老图重新写成新图。
        if (row.getId().equals(changes.latestId(userId, row.getScene()))) {
            publish(account, scene, decision.passed() ? row.getObjectKey() : null);
            retireSuperseded(userId, scene, row.getObjectKey());
        } else if (!decision.passed() && row.getObjectKey().equals(published(account, scene))) {
            publish(account, scene, null);
        }
        if (decision.human()) {
            row.setStatus(decision.passed() ? MediaChangeStatus.PASSED.name() : MediaChangeStatus.REJECTED.name());
            changes.finish(row);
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

    /** 同一账号行锁下核对上一张公开图片。 */
    private static String published(UserAccountDO account, ImageScene scene) {
        return scene == ImageScene.AVATAR ? account.getAvatarKey() : account.getBackgroundKey();
    }

    /** 只更新对应公开列，拒绝后所有人按当前配置选择默认图。 */
    private void publish(UserAccountDO account, ImageScene scene, String key) {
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
