package com.voice.user.service.impl;

import com.voice.infrastructure.media.ImageScene;
import com.voice.user.model.MediaReviewDecision;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 一个需审核的图片场景对应一个处理器，启动时检查重复注册及缺失的场景。
 *
 * @author scx
 */
public record MediaReviewHandler(
        /** 数据库存储的审核场景。 */
        ImageScene scene,
        /** 资源状态与该场景的关联业务在同一事务内更新。 */
        Consumer<MediaReviewDecision> action) {

    /** 非审核场景及缺失的回调不能注册为策略。 */
    public MediaReviewHandler {
        if (scene == null || !scene.needsReview() || action == null) {
            throw new IllegalStateException("图片审核处理器配置错误 " + scene);
        }
    }

    /** 给同一资源应用一次审核结论。 */
    void complete(MediaReviewDecision decision) {
        action.accept(decision);
    }

    /** 索引只允许在启动时建立，免审场景禁止进入注册表。 */
    static Map<ImageScene, MediaReviewHandler> index(List<MediaReviewHandler> handlers) {
        var registered = new EnumMap<ImageScene, MediaReviewHandler>(ImageScene.class);
        for (MediaReviewHandler handler : handlers) {
            ImageScene scene = handler.scene();
            if (registered.putIfAbsent(scene, handler) != null) {
                throw new IllegalStateException("重复图片审核处理器 " + scene);
            }
        }
        // 新场景漏配时阻止启动，避免运行到写回阶段才发现。
        for (ImageScene scene : ImageScene.values()) {
            if (scene.needsReview() && !registered.containsKey(scene)) {
                throw new IllegalStateException("缺少图片审核处理器 " + scene);
            }
        }
        return Map.copyOf(registered);
    }
}
