package com.voice.infrastructure.media;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 按文件头识别图片。不使用客户端传来的文件名。
 *
 * @author scx
 */
public final class ImageTypes {
    private ImageTypes() {
    }

    /**
     * 识别图片的内容类型。不是已知图片时拒绝。
     *
     * @param body 文件内容
     * @return 内容类型
     */
    public static String contentType(byte[] body) {
        return contentType(body, boxBrand(body));
    }

    /** 上传时复用已经读取的容器品牌，避免反馈图片重复解析文件头。 */
    static String contentType(byte[] body, String brand) {
        // 没有内容就没有文件头可认。
        if (body == null || body.length == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片内容为空");
        }
        // 只认文件头。客户端传来的扩展名和 Content-Type 都不采用，避免改后缀混入。
        if (starts(body, 0, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})) {
            return "image/jpeg";
        }
        if (starts(body, 0, new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47})) {
            return "image/png";
        }
        if (starts(body, 0, "GIF8")) {
            return "image/gif";
        }
        if (starts(body, 0, "RIFF") && starts(body, 8, "WEBP")) {
            return "image/webp";
        }
        if (starts(body, 0, new byte[]{0x00, 0x00, 0x00, 0x0C, 0x6A, 0x50, 0x20, 0x20})) {
            return "image/jp2";
        }
        if (starts(body, 0, new byte[]{0x00, 0x00, 0x00, 0x0C, 0x4A, 0x58, 0x4C, 0x20}) || starts(body, 0, new byte[]{(byte) 0xFF, 0x0A})) {
            return "image/jxl";
        }
        if (starts(body, 0, new byte[]{0x49, 0x49, 0x2A, 0x00}) || starts(body, 0, new byte[]{0x4D, 0x4D, 0x00, 0x2A})) {
            return "image/tiff";
        }
        if (starts(body, 0, new byte[]{0x00, 0x00, 0x01, 0x00})) {
            return "image/x-icon";
        }
        if (starts(body, 0, "BM") && body.length >= 14) {
            return "image/bmp";
        }
        if (starts(body, 0, "8BPS")) {
            return "image/vnd.adobe.photoshop";
        }
        if (starts(body, 0, new byte[]{0x76, 0x2F, 0x31, 0x01})) {
            return "image/x-exr";
        }
        if (starts(body, 0, "qoif")) {
            return "image/qoi";
        }
        if (brand != null) {
            return switch (brand) {
                case "avif", "avis" -> "image/avif";
                case "heic", "heix", "hevc", "hevx", "mif1", "msf1" -> "image/heic";
                case "heif", "heim", "heis" -> "image/heif";
                // 视频和其他 ftyp 品牌不能当成图片存。
                default -> reject();
            };
        }
        // 前面的魔数都没对上时再看 PNM。P1 到 P3 的 ASCII 变体不收。
        if (netpbm(body)) {
            return switch (body[1]) {
                case '4' -> "image/x-portable-bitmap";
                case '5' -> "image/x-portable-graymap";
                default -> "image/x-portable-pixmap";
            };
        }
        // 文本图没有固定魔数，只看开头是不是 svg，避免把普通 XML 放进来。
        if (svg(body)) {
            return "image/svg+xml";
        }
        // 认不出来的字节不能靠扩展名放进桶。
        return reject();
    }

    /**
     * 内容类型对应的对象键后缀。
     *
     * @param contentType 内容类型
     * @return 小写后缀，不带点
     */
    public static String extension(String contentType) {
        // 后缀必须和识别出的类型对应，未知类型不能编一个扩展名。
        return switch (contentType) {
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            case "image/gif" -> "gif";
            case "image/webp" -> "webp";
            case "image/jp2" -> "jp2";
            case "image/jxl" -> "jxl";
            case "image/tiff" -> "tif";
            case "image/x-icon" -> "ico";
            case "image/bmp" -> "bmp";
            case "image/vnd.adobe.photoshop" -> "psd";
            case "image/x-exr" -> "exr";
            case "image/qoi" -> "qoi";
            case "image/avif" -> "avif";
            case "image/heic" -> "heic";
            case "image/heif" -> "heif";
            case "image/x-portable-bitmap" -> "pbm";
            case "image/x-portable-graymap" -> "pgm";
            case "image/x-portable-pixmap" -> "ppm";
            case "image/svg+xml" -> "svg";
            default -> reject();
        };
    }

    private static String reject() {
        throw new BizException(ErrorCode.BAD_REQUEST, "图片类型不支持");
    }

    /**
     * 提取 ISO BMFF 的 ftyp 主品牌，供图片和反馈视频共用。
     */
    static String boxBrand(byte[] body) {
        // 不是 BMFF 容器就交给后面的格式。
        if (body == null || !starts(body, 4, "ftyp")) {
            return null;
        }
        // 品牌字段还没写全，不能把残缺头当成 avif 或 heic。
        if (body.length < 12) {
            return null;
        }
        return new String(body, 8, 4, StandardCharsets.US_ASCII);
    }

    private static boolean netpbm(byte[] body) {
        return body.length >= 3 && body[0] == 'P' && (body[1] == '4' || body[1] == '5' || body[1] == '6')
                && (body[2] == ' ' || body[2] == '\n' || body[2] == '\r' || body[2] == '\t');
    }

    private static boolean svg(byte[] body) {
        // UTF-8 BOM 不能算进标签，否则带 BOM 的 svg 会被拒。
        int start = body.length >= 3 && body[0] == (byte) 0xEF && body[1] == (byte) 0xBB && body[2] == (byte) 0xBF ? 3 : 0;
        int end = Math.min(body.length, start + 512);
        String head = new String(body, start, end - start, StandardCharsets.UTF_8).stripLeading().toLowerCase(Locale.ROOT);
        return head.startsWith("<svg") || (head.startsWith("<?xml") && head.contains("<svg"));
    }

    private static boolean starts(byte[] body, int offset, String text) {
        byte[] prefix = text.getBytes(StandardCharsets.US_ASCII);
        return starts(body, offset, prefix);
    }

    private static boolean starts(byte[] body, int offset, byte[] prefix) {
        // 文件比特征还短时不可能是这种格式。
        if (body.length < offset + prefix.length) {
            return false;
        }
        // 有一个字节不同就不是这个文件头。
        for (int i = 0; i < prefix.length; i++) {
            if (body[offset + i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
