package com.voice.infrastructure.media;

import com.voice.infrastructure.media.model.MediaUpload;
import com.voice.infrastructure.media.model.StoredObject;

/**
 * 媒体存储。图片和视频共用对象键和展示地址转换规则。
 *
 * @author scx
 */
public interface MediaStorageService {
    /**
     * 上传媒体文件。按场景写入对应目录，同一个键不覆盖。
     *
     * @param upload 文件来源、大小和场景
     * @return 对象键和公开地址
     */
    StoredObject uploadImage(MediaUpload upload);

    /**
     * 把对象键拼成 CloudFront 地址。空键或未配置域名时返回空。
     *
     * @param objectKey 对象键
     * @return 公开地址。没有对象键或未配置域名时为空
     */
    String publicUrl(String objectKey);
}
