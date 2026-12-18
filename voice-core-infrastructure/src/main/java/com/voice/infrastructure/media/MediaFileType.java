package com.voice.infrastructure.media;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

import java.nio.ByteBuffer;
import java.util.Set;

/**
 * 上传文件的实际类型和存储后缀。图片共用识别规则，只有反馈场景额外允许视频。
 *
 * @author scx
 */
record MediaFileType(
        /** 对象存储的内容类型。 */
        String contentType,
        /** 服务端生成的文件后缀，不带点。 */
        String extension
) {
    /** 单个附件最多 50 MB。 */
    private static final long MAX_BYTES = 50L * 1024 * 1024;
    /** 反馈允许的 MP4 和 QuickTime 容器品牌，排除 M4A、HEIC 等其他格式。 */
    private static final Set<String> VIDEO_BRANDS = Set.of("qt  ", "isom", "iso2", "iso3", "iso4", "iso5", "iso6",
            "mp41", "mp42", "avc1", "M4V ", "MSNV", "dash");

    /** 仅根据场景和文件头确定类型，不使用客户端提供的文件名或 MIME。 */
    static MediaFileType detect(ImageScene scene, byte[] head, long size) {
        String brand = ImageTypes.boxBrand(head);
        boolean feedback = scene.isFeedback();
        if (feedback) {
            if (size > MAX_BYTES) {
                throw new BizException(ErrorCode.BAD_REQUEST, "单个反馈附件最多50MB");
            }
            // 视频与 HEIC、AVIF 共用容器，只有明确的视频品牌才走视频分支。
            if (brand != null && VIDEO_BRANDS.contains(brand)) {
                return video(brand, head, size);
            }
        }
        // 其余文件统一按图片识别。反馈附件不接收可嵌入脚本的 SVG。
        String type = ImageTypes.contentType(head, brand);
        if (feedback && "image/svg+xml".equals(type)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "反馈不支持 SVG");
        }
        return new MediaFileType(type, ImageTypes.extension(type));
    }

    /** 检查视频容器声明的首段长度，拒绝只拼接 ftyp 和品牌的截断文件。 */
    private static MediaFileType video(String brand, byte[] head, long size) {
        // ftyp 至少需要长度、类型、主品牌和次版本各四字节，后续兼容品牌也以四字节为单位。
        int length = ByteBuffer.wrap(head).getInt();
        if (head.length < 16 || length < 16 || length > size || length % 4 != 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "反馈视频文件头不正确");
        }
        return "qt  ".equals(brand)
                ? new MediaFileType("video/quicktime", "mov")
                : new MediaFileType("video/mp4", "mp4");
    }
}
