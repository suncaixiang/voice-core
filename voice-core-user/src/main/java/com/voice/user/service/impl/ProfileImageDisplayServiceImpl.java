package com.voice.user.service.impl;

import com.voice.config.service.UserSettingService;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dao.MediaChangeRequestMapper;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.enums.ImageReviewStatus;
import com.voice.user.model.ProfileImagePair;
import com.voice.user.model.ProfileImageRow;
import com.voice.user.model.ProfileImageView;
import com.voice.user.service.ProfileImageDisplayService;
import com.voice.user.util.ProfileImages;
import jakarta.annotation.Resource;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 待审原图只对本人可见。默认图按当前配置选择，不能当作编辑键。
 *
 * @author scx
 */
@Service
public class ProfileImageDisplayServiceImpl implements ProfileImageDisplayService {
    /** 本人最近的提交。 */
    @Resource
    private MediaChangeRequestMapper changes;
    /** 账号公开头像及性别。 */
    @Resource
    private UserAccountMapper accounts;
    /** 用户默认图片。 */
    @Resource
    private UserSettingService settings;

    /** 一次查出本人的两种提交，访客无需读取任何换图申请。 */
    @Override
    public ProfileImagePair profile(String viewer, String userId, String gender, String avatar, String background) {
        if (userId != null && userId.equals(viewer)) {
            var rows = changes.currentImages(userId);
            return new ProfileImagePair(own(rows, ImageScene.AVATAR, gender, avatar),
                    own(rows, ImageScene.BACKGROUND, gender, background));
        }
        return new ProfileImagePair(visible(ImageScene.AVATAR, gender, avatar),
                visible(ImageScene.BACKGROUND, gender, background));
    }

    /** 未经业务提交的第三方头像可公开，不虚构审核状态。 */
    private ProfileImageView own(List<ProfileImageRow> rows, ImageScene scene, String gender, String published) {
        for (var row : rows) {
            if (scene.name().equals(row.getScene())) {
                var status = ImageReviewStatus.fromResource(row.getResourceStatus());
                if (status == ImageReviewStatus.PENDING || status == ImageReviewStatus.PASSED) {
                    return new ProfileImageView(row.getObjectKey(), row.getObjectKey(), status);
                }
                return new ProfileImageView(settings.defaultImage(scene, gender), null, status);
            }
        }
        String key = ProfileImages.publicKey(published);
        return new ProfileImageView(key == null ? settings.defaultImage(scene, gender) : key, key, null);
    }

    /** 公开资料不返回编辑键或审核结论。 */
    private ProfileImageView visible(ImageScene scene, String gender, String published) {
        String key = ProfileImages.publicKey(published);
        return new ProfileImageView(key == null ? settings.defaultImage(scene, gender) : key, null, null);
    }

    /** 仅在本页包含本人时查一次提交，缺图时按性别复用本页默认值。 */
    @Override
    public Map<String, String> avatars(String viewer, List<String> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        Map<String, String> result = new ConcurrentHashMap<>();
        Map<String, Optional<String>> defaults = new ConcurrentHashMap<>();
        for (var account : accounts.listPublicAvatars(userIds)) {
            String id = account.getUserId();
            String key = ProfileImages.publicKey(account.getAvatarKey());
            if (id.equals(viewer)) {
                key = own(changes.currentImages(id), ImageScene.AVATAR, account.getGender(), key).displayKey();
            } else if (key == null) {
                String gender = account.getGender();
                key = defaults.computeIfAbsent(gender == null ? "" : gender,
                        ignored -> Optional.ofNullable(settings.defaultImage(ImageScene.AVATAR, gender))).orElse(null);
            }
            if (key != null) {
                result.put(id, key);
            }
        }
        return result;
    }
}
