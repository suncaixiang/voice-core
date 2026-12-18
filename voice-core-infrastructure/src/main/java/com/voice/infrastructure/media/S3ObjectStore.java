package com.voice.infrastructure.media;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.InputStreamSource;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * S3 读写。同一个对象键使用 If-None-Match，已存在时不覆盖。
 *
 * @author scx
 */
final class S3ObjectStore implements ObjectStore {
    private static final Logger log = LoggerFactory.getLogger(S3ObjectStore.class);

    private final S3Client client;
    private final MediaStorageProperties properties;

    S3ObjectStore(S3Client client, MediaStorageProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    @Override
    public void putStream(String key, InputStreamSource source, long size, String contentType) {
        // 由 SDK 按需打开流，避免把多个视频同时读进堆内存。
        RequestBody body = RequestBody.fromContentProvider(() -> {
            try {
                return source.getInputStream();
            } catch (IOException ex) {
                throw new UncheckedIOException("上传文件读取失败", ex);
            }
        }, size, contentType);
        put(key, body, size, contentType);
    }

    /** 普通图片与反馈流式上传共用防覆盖条件。 */
    private void put(String key, RequestBody body, long size, String contentType) {
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(properties.getBucket())
                .key(key)
                .contentType(contentType)
                .contentLength(size)
                .ifNoneMatch("*")
                .build();
        try {
            client.putObject(request, body);
        } catch (S3Exception ex) {
            // If-None-Match 碰到已有对象返回 412，不能覆盖别人刚传的图。
            if (ex.statusCode() == 412) {
                throw new com.voice.common.error.BizException(com.voice.common.error.ErrorCode.CONFLICT, "对象已存在");
            }
            log.warn("对象写入失败 objectKey={} status={}", key, ex.statusCode());
            throw ex;
        }
    }

    @Override
    public void delete(String key) {
        try {
            client.deleteObject(DeleteObjectRequest.builder().bucket(properties.getBucket()).key(key).build());
        } catch (NoSuchKeyException ex) {
            // 对象已经不在，删除按成功，清理任务不用重试。
            log.info("待删除对象不存在 objectKey={}", key);
        } catch (S3Exception ex) {
            // 有的兼容实现用 404 而不是 NoSuchKey，同样按已删除处理。
            if (ex.statusCode() == 404) {
                return;
            }
            // 清理任务必须知道删除是否成功，失败时保留待清理的记录。
            throw ex;
        }
    }

    @Override
    public boolean exists(String key) {
        try {
            client.headObject(HeadObjectRequest.builder().bucket(properties.getBucket()).key(key).build());
            return true;
        } catch (NoSuchKeyException ex) {
            // 对象不存在是正常结果，不能当成存储故障。
            return false;
        } catch (S3Exception ex) {
            // 兼容实现用 404 表示没有这个键。
            if (ex.statusCode() == 404) {
                return false;
            }
            // 权限或网络错误要抛出，不能把故障当成对象不存在。
            log.warn("对象查询失败 objectKey={} status={}", key, ex.statusCode());
            throw ex;
        }
    }
}
