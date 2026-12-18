package com.voice.infrastructure.media.model;

import com.voice.infrastructure.media.ImageScene;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.InputStreamSource;

/**
 * 上传场景与可重复打开的文件流。文件头校验和对象存储各自读取，不复制整段视频。
 *
 * @author scx
 */
public record MediaUpload(
        /** 决定允许的格式、存储目录和访问方式。 */
        ImageScene scene,
        /** 每次调用都可以从头读取的文件来源。 */
        InputStreamSource source,
        /** 服务端取得的文件字节数。 */
        long byteSize
) {
    /** 第三方头像转存时直接复用已下载的图片字节。 */
    public MediaUpload(ImageScene scene, byte[] content) {
        this(scene, new ByteArrayResource(content), content.length);
    }
}
