package com.voice.user.util;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.service.MediaResourceService;

/**
 * 运营后台图校验。旗帜、Banner、默认图和房间背景都走这一套。
 *
 * @author scx
 */
public final class AdminImages {
    private AdminImages() {
    }

    /**
     * 对象键必须是运营后台场景，且已经写入 media_resource。
     *
     * @param resources 图片资源
     * @param objectKey 对象键
     * @param message   校验失败时的说明
     * @return 原对象键
     */
    public static String requireUploaded(MediaResourceService resources, String objectKey, String message) {
        // 别的场景或未登记的键不能挂到运营配置上。
        if (!ImageScene.ADMIN.matches(objectKey) || resources.find(ImageScene.ADMIN, objectKey) == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, message);
        }
        return objectKey;
    }
}
