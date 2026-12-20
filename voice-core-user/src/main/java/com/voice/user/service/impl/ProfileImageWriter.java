package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.config.service.UserSettingService;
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
    /** 运营配置的默认图。 */
    @Resource
    private UserSettingService userSettings;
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
     * 本人和其他用户共用公开键。换图、清图与审核写回按同一账号串行执行。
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
        String submitted = mediaChanges.submittedKey(account.getUserId(), scene, published);
        String next = ProfileImages.resolve(submitted, requested);
        // 键没变就不动审核单，避免同一张图被重复提交。
        if (!ProfileImages.changed(submitted, next)) {
            return;
        }
        // 空串是清图：公开键抹掉，进行中的审核也取消，防止审核回调恢复原图。
        if (next == null) {
            writePublished(account, scene, null);
            mediaChanges.cancelOpen(account.getUserId(), scene);
            return;
        }
        MediaResourceDO resource = requireImage(scene, next, message);
        // 同一事务内绑定审核单并切换默认图，机审仅在提交成功后执行。
        long reviewId = mediaReviews.open(resource);
        mediaChanges.submit(account.getUserId(), scene, resource, published, reviewId);
        writePublished(account, scene, userSettings.defaultImage(scene, account.getGender()));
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

    /** 单独写公开键，清图或无默认图时也要写入空值。 */
    private void writePublished(UserAccountDO account, ImageScene scene, String objectKey) {
        // 只写当前场景的列，避免触碰另一个场景的审核结果。
        if (scene == ImageScene.AVATAR) {
            accounts.updateAvatarKey(account.getId(), objectKey);
            return;
        }
        accounts.updateBackgroundKey(account.getId(), objectKey);
    }
}
