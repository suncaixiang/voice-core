package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.model.command.CompleteProfileCommand;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.util.ProfileImages;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.service.MediaChangeService;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.MediaReviewService;
import java.util.ArrayList;
import java.util.List;

/**
 * 在账号锁内提交或清除头像和背景图申请，只修改对应的公开键。
 *
 * @author scx
 */
@Component
class ProfileImageWriter {
    /** 当前账号公开图片。 */
    @Resource
    private UserAccountMapper accounts;
    /** 上传资源。 */
    @Resource
    private MediaResourceService mediaResources;
    /** 当前换图申请。 */
    @Resource
    private MediaChangeService mediaChanges;
    /** 审核登记和提交后唤醒。 */
    @Resource
    private MediaReviewService mediaReviews;

    /**
     * 提交中的新图仅本人可见，保留其他用户仍可见的公开键。换图、清图与审核写回按同一账号串行执行。
     */
    void applyImages(UserAccountDO account, CompleteProfileCommand command) {
        // 使用本次事务锁定的图片键，避免重复读取账号行。
        List<Long> reviewIds = new ArrayList<>();
        applyImage(account, ImageScene.AVATAR, command.avatarKey(), "头像不正确", reviewIds);
        applyImage(account, ImageScene.BACKGROUND, command.backgroundKey(), "背景图不正确", reviewIds);
        // 资料与换图申请提交后才允许执行审核。
        mediaReviews.runMachine(reviewIds);
    }

    /**
     * 不传则保留当前申请。传空串则清掉已公开的图，并取消审核中的变更。
     */
    private void applyImage(UserAccountDO account, ImageScene scene, String requested, String message, List<Long> reviewIds) {
        String published = scene == ImageScene.AVATAR ? account.getAvatarKey() : account.getBackgroundKey();
        // 未传图片或回传当前展示键时，不取消待审申请，也不把运营默认图当成用户上传图。
        if (requested == null || (!requested.isBlank() && requested.strip().equals(published))) {
            return;
        }
        if (requested.isBlank()) {
            // 机审拒绝后公开键可能已为空，仍要终止该次申请，防止人工改判恢复已清除的图。
            clearPublished(account, scene);
            mediaChanges.cancelOpen(account.getUserId(), scene);
            return;
        }
        String submitted = mediaChanges.submittedKey(account.getUserId(), scene, published);
        String next = ProfileImages.resolve(submitted, requested);
        // 键没变就不动审核单，避免同一张图被重复提交。
        if (!ProfileImages.changed(submitted, next)) {
            return;
        }
        MediaResourceDO resource = requireImage(scene, next, message);
        // 只登记本人可见的新图，其他用户在审核期间继续读取原公开键。
        long reviewId = mediaReviews.open(resource);
        mediaChanges.submit(account.getUserId(), scene, resource, published, reviewId);
        reviewIds.add(reviewId);
    }

    /** 校验上传场景和存储记录，是否可领取由审核单创建时的条件更新决定。 */
    private MediaResourceDO requireImage(ImageScene scene, String next, String message) {
        // 对象键前缀必须对上场景，防止把头像键写成背景图。
        if (!scene.matches(next)) {
            throw new BizException(ErrorCode.BAD_REQUEST, message);
        }
        MediaResourceDO resource = mediaResources.find(scene, next);
        // 库里没有这条上传记录，不能拿客户端随便传的键当已上传。
        if (resource == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, message);
        }
        return resource;
    }

    /** 主动清图只影响本次提交的图片列。 */
    private void clearPublished(UserAccountDO account, ImageScene scene) {
        // 只写当前场景的列，避免触碰另一个场景的审核结果。
        if (scene == ImageScene.AVATAR) {
            accounts.updateAvatarKey(account.getId(), null);
            return;
        }
        accounts.updateBackgroundKey(account.getId(), null);
    }
}
