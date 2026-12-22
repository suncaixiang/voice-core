package com.voice.infrastructure.media;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

import java.nio.ByteBuffer;
import java.util.Set;

/**
 * 上传文件的实际类型和存储后缀。图片共用识别规则，反馈和举报场景额外允许视频。
 *
 * @author scx
 */
record MediaFileType(
        /** 对象存储的内容类型。 */
        String contentType,
        /** 服务端生成的文件后缀，不带点。 */
        String extension
) {
    /** 所有上传场景的单文件上限为 50 MiB。 */
    private static final long MAX_BYTES = 50L * 1024 * 1024;
    /** 附件允许的 MP4 和 QuickTime 容器品牌，排除 M4A、HEIC 等其他格式。 */
    private static final Set<String> VIDEO_BRANDS = Set.of("qt  ", "isom", "iso2", "iso3", "iso4", "iso5", "iso6",
            "mp41", "mp42", "avc1", "M4V ", "MSNV", "dash");

    /** 仅根据场景和文件头确定类型，不使用客户端提供的文件名或 MIME。 */
    static MediaFileType detect(ImageScene scene, byte[] head, long size) {
        if (size > MAX_BYTES) {
            throw new BizException(ErrorCode.BAD_REQUEST, "单个文件最多50 MiB");
        }
        String brand = ImageTypes.boxBrand(head);
        boolean supportsVideo = scene.supportsVideo();
        if (supportsVideo && brand != null && VIDEO_BRANDS.contains(brand)) {
            return video(brand, head, size);
        }
        // 其余文件统一按图片识别。附件不接收可嵌入脚本的 SVG。
        String type = ImageTypes.contentType(head, brand);
        if (supportsVideo && "image/svg+xml".equals(type)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "附件不支持 SVG");
        }
        return new MediaFileType(type, ImageTypes.extension(type));
    }

    /** 检查视频容器声明的首段长度，拒绝只拼接 ftyp 和品牌的截断文件。 */
    private static MediaFileType video(String brand, byte[] head, long size) {
        // ftyp 至少需要长度、类型、主品牌和次版本各四字节，后续兼容品牌也以四字节为单位。
        int length = ByteBuffer.wrap(head).getInt();
        if (head.length < 16 || length < 16 || length > size || length % 4 != 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "视频文件头不正确");
        }
        return "qt  ".equals(brand)
                ? new MediaFileType("video/quicktime", "mov")
                : new MediaFileType("video/mp4", "mp4");
    }
}
