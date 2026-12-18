package com.voice.user.service.impl;

import com.voice.infrastructure.media.ImageScene;
import com.voice.user.service.MediaChangeService;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.MomentImageReviewService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 声明各场景的审核副作用，资源状态先于关联资料更新。
 *
 * @author scx
 */
@Configuration(proxyBeanMethods = false)
public class MediaReviewHandlers {
    /** 仅资源状态对房间封面可见，不写入换图申请。 */
    @Bean
    MediaReviewHandler coverReview(MediaResourceService resources) {
        return new MediaReviewHandler(ImageScene.ROOM_COVER, result ->
                resources.complete(result.resourceId(), result.passed()));
    }

    /** 头像结论同时更新换图申请。 */
    @Bean
    MediaReviewHandler avatarReview(MediaChangeService changes) {
        return new MediaReviewHandler(ImageScene.AVATAR, changes::complete);
    }

    /** 用户背景图沿用头像的换图规则。 */
    @Bean
    MediaReviewHandler backgroundReview(MediaChangeService changes) {
        return new MediaReviewHandler(ImageScene.BACKGROUND, changes::complete);
    }

    /** 动态单图审核完成后同步检查整条动态的展示状态。 */
    @Bean
    MediaReviewHandler momentReview(MediaResourceService resources, MomentImageReviewService images) {
        return new MediaReviewHandler(ImageScene.MOMENT, result -> {
            // 图片与动态同步写回，任一步失败时都由外层事务回滚。
            resources.complete(result.resourceId(), result.passed());
            images.onImageReviewed(result.resourceId(), result.passed());
        });
    }
}
