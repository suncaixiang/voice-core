package com.voice.user.service;

import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dataobject.MediaChangeRequestDO;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.model.MediaReviewDecision;

/**
 * App 用户更换头像或背景图。机审先决定是否展示，人工定案后结束申请。
 *
 * @author scx
 */
public interface MediaChangeService {
    /**
     * 最近提交的对象键，仅供资料保存时去重，不得直接展示。
     *
     * @param userId    用户主键
     * @param scene        场景
     * @param publishedKey 已公开的对象键
     * @return 最近提交的对象键。没有图时为空
     */
    String submittedKey(String userId, ImageScene scene, String publishedKey);

    /**
     * 提交一次换图。保留仍公开的旧图复核资格，取消已被替换的待审申请。
     *
     * @param userId   用户主键
     * @param scene       场景
     * @param resource    新图片
     * @param previousKey 当前已公开的对象键
     * @param reviewId    本次提交的审核单编号
     * @return 新的变更记录
     */
    MediaChangeRequestDO submit(String userId, ImageScene scene, MediaResourceDO resource,
                                String previousKey, long reviewId);

    /**
     * 取消这个场景里尚未完成的换图。已公开的图不变。
     *
     * @param userId 用户主键
     * @param scene     场景
     */
    void cancelOpen(String userId, ImageScene scene);

    /** 只更新本次审核绑定的有效申请。机审先更新展示，人工决定后关闭申请。 */
    void complete(MediaReviewDecision decision);
}
