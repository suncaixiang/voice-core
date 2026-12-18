package com.voice.infrastructure.contentsecurity;

import com.voice.infrastructure.contentsecurity.model.ImageModerationResult;

/**
 * 同步图片审核。只接受服务端生成或已经校验过的图片地址，不接受客户端任意 URL。
 *
 * @author scx
 */
public interface ContentSecurityService {
    /**
     * 审核一张图片。返回结果的 passed 为 false 时禁止发布。
     *
     * @param imageUrl 服务端持有的 https 图片地址。可以带临时签名，日志不会记录查询串
     * @param dataId   业务编号，1 到 64 位字母、数字、点、下划线或短横线
     * @return 审核结果。配置不可用、超时、异常都不是通过
     */
    ImageModerationResult moderateImage(String imageUrl, String dataId);
}
