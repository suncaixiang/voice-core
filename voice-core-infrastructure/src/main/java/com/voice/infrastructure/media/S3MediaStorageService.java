package com.voice.infrastructure.media;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.media.model.MediaUpload;
import com.voice.infrastructure.media.model.StoredObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 媒体文件按场景写入对应目录。同一个对象键不覆盖。
 *
 * @author scx
 */
public class S3MediaStorageService implements MediaStorageService {
    private static final Logger log = LoggerFactory.getLogger(S3MediaStorageService.class);
    private static final ZoneId ZONE = ZoneId.of("GMT+3");
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    private final ObjectStore store;
    private final MediaStorageProperties properties;

    public S3MediaStorageService(ObjectStore store, MediaStorageProperties properties) {
        this.store = store;
        this.properties = properties;
    }

    @Override
    public StoredObject uploadImage(MediaUpload upload) {
        requireStore();
        if (upload == null || upload.scene() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片场景不正确");
        }
        // 场景规则只在识别时判断一次，存储与资源登记使用同一份类型信息。
        ImageScene scene = upload.scene();
        MediaFileType type = MediaFileType.detect(scene, header(upload), upload.byteSize());
        String key = scene.directory() + "/" + day() + "/" + newId() + "." + type.extension();
        store.putStream(key, upload.source(), upload.byteSize(), type.contentType());
        // 统一记录上传结果，避免在日志中暴露可直接访问的文件路径。
        log.info("媒体文件已保存 scene={} contentType={} byteSize={}", scene, type.contentType(), upload.byteSize());
        return stored(key, type.contentType(), publicUrl(key));
    }

    @Override
    public String publicUrl(String objectKey) {
        // 没有对象键时不能拼出一个指向桶根的地址。
        if (objectKey == null || objectKey.isBlank()) {
            return null;
        }
        String domain = domain();
        // 没配 CloudFront 时不返回相对路径，调用方按没有公开地址处理。
        if (domain.isBlank()) {
            return null;
        }
        return domain + "/" + objectKey.strip();
    }

    private void requireStore() {
        // 存储没启用时 Bean 仍在，上传要明确失败，不能写到空客户端。
        if (store == null) {
            throw new BizException(ErrorCode.INTERNAL, "对象存储配置不可用");
        }
    }

    /** 当前格式识别最多检查前 512 字节，上传时由存储客户端重新打开完整文件。 */
    private static byte[] header(MediaUpload upload) {
        if (upload.source() == null || upload.byteSize() <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "上传文件不能为空");
        }
        try (InputStream stream = upload.source().getInputStream()) {
            return stream.readNBytes(512);
        } catch (IOException ex) {
            // 文件来源不可读时不能登记资源，允许客户端重新选择文件。
            throw new BizException(ErrorCode.BAD_REQUEST, "上传文件读取失败", ex);
        }
    }

    private String domain() {
        // 没配域名时按空串处理，避免对 null 调 strip。
        String domain = properties.getCloudfrontDomain() == null ? "" : properties.getCloudfrontDomain().strip();
        // 配置末尾的斜杠会和对象键的斜杠叠成双斜杠，公开地址会 404。
        while (domain.endsWith("/")) {
            domain = domain.substring(0, domain.length() - 1);
        }
        return domain;
    }

    private static StoredObject stored(String objectKey, String contentType, String url) {
        StoredObject stored = new StoredObject();
        stored.setObjectKey(objectKey);
        stored.setContentType(contentType);
        stored.setUrl(url);
        return stored;
    }

    private static String day() {
        return LocalDate.now(ZONE).format(DAY);
    }

    private static String newId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
