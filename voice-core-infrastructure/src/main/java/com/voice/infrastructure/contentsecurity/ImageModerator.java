package com.voice.infrastructure.contentsecurity;

import com.aliyun.green20220302.models.ImageModerationRequest;
import com.aliyun.green20220302.models.ImageModerationResponse;

/**
 * 一次图片审核调用。生产实现是单例 SDK Client，测试用替身。
 *
 * @author scx
 */
interface ImageModerator {
    /**
     * 调用阿里云 ImageModeration。
     *
     * @param request 服务名和参数
     * @return 审核响应
     */
    ImageModerationResponse moderate(ImageModerationRequest request) throws Exception;
}
