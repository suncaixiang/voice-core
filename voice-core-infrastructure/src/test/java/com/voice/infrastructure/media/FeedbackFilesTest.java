package com.voice.infrastructure.media;

import com.voice.common.error.BizException;
import com.voice.infrastructure.media.model.MediaUpload;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.core.io.ByteArrayResource;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 反馈和举报的图片、视频共用媒体地址，其他场景仅接受图片。
 *
 * @author scx
 */
class FeedbackFilesTest {
    /** 相同容器的图片、视频分别识别，附件场景允许上传视频。 */
    @ParameterizedTest
    @EnumSource(value = ImageScene.class, names = {"FEEDBACK", "LOGIN_FEEDBACK", "REPORT"})
    void detectsVideoAndImageWithoutTrustingFileNames(ImageScene scene) {
        var store = mock(ObjectStore.class);
        var properties = new MediaStorageProperties();
        properties.setCloudfrontDomain("https://cdn.example.invalid/");
        var service = new S3MediaStorageService(store, properties);
        var mp4 = container("mp42");
        var file = service.uploadImage(new MediaUpload(scene, mp4, 50L * 1024 * 1024));
        assertTrue(scene.matches(file.getObjectKey()));
        assertEquals(scene == ImageScene.LOGIN_FEEDBACK, file.getObjectKey().startsWith("feedback/login/"));
        assertTrue(file.getObjectKey().endsWith(".mp4"));
        assertEquals("https://cdn.example.invalid/" + file.getObjectKey(), file.getUrl());
        assertEquals(file.getUrl(), service.publicUrl(file.getObjectKey()));
        verify(store).putStream(file.getObjectKey(), mp4, 50L * 1024 * 1024, "video/mp4");
        assertThrows(BizException.class, () -> ImageTypes.contentType(mp4.getByteArray()));
        var mov = service.uploadImage(new MediaUpload(scene, container("qt  "), 20));
        assertEquals("video/quicktime", mov.getContentType());
        assertEquals("https://cdn.example.invalid/" + mov.getObjectKey(), mov.getUrl());
        assertTrue(mov.getObjectKey().endsWith(".mov"));
        var heic = service.uploadImage(new MediaUpload(scene, container("heic"), 20));
        assertEquals("image/heic", heic.getContentType());
        assertEquals("https://cdn.example.invalid/" + heic.getObjectKey(), heic.getUrl());
        assertTrue(heic.getObjectKey().endsWith(".heic"));
        assertEquals("image/png", service.uploadImage(new MediaUpload(scene, new ByteArrayResource(
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47}), 4)).getContentType());
    }

    /** 含运营图在内的所有纯图片场景都必须拒绝两种视频，不能写入存储。 */
    @Test
    void onlyEvidenceAndFeedbackAcceptVideos() {
        var store = mock(ObjectStore.class);
        var service = new S3MediaStorageService(store, new MediaStorageProperties());
        assertFalse(ImageScene.FEEDBACK.needsReview());
        assertFalse(ImageScene.LOGIN_FEEDBACK.needsReview());
        assertFalse(ImageScene.REPORT.needsReview());
        for (ImageScene scene : ImageScene.values()) {
            if (scene != ImageScene.FEEDBACK && scene != ImageScene.LOGIN_FEEDBACK && scene != ImageScene.REPORT) {
                var mp4 = new MediaUpload(scene, container("mp42"), 20);
                var mov = new MediaUpload(scene, container("qt  "), 20);
                assertThrows(BizException.class, () -> service.uploadImage(mp4));
                assertThrows(BizException.class, () -> service.uploadImage(mov));
            }
        }
        verifyNoInteractions(store);
    }

    /** 反馈和普通图片共用格式识别，AVIF 不能被当成视频。 */
    @Test
    void imageFormatsAreShared() {
        var service = new S3MediaStorageService(mock(ObjectStore.class), new MediaStorageProperties());
        for (ImageScene scene : ImageScene.values()) {
            var file = service.uploadImage(new MediaUpload(scene, container("avif"), 50L * 1024 * 1024));
            assertEquals("image/avif", file.getContentType());
            assertTrue(file.getObjectKey().endsWith(".avif"));
            assertThrows(BizException.class, () -> service.uploadImage(
                    new MediaUpload(scene, container("avif"), 50L * 1024 * 1024 + 1)));
        }
    }

    /** 超限和伪装类型都要在访问对象存储前拒绝。 */
    @ParameterizedTest
    @EnumSource(value = ImageScene.class, names = {"FEEDBACK", "LOGIN_FEEDBACK", "REPORT"})
    void rejectsOversizeAndUnsafeTypes(ImageScene scene) {
        var service = new S3MediaStorageService(mock(ObjectStore.class), new MediaStorageProperties());
        var video = container("isom");
        assertThrows(BizException.class, () -> service.uploadImage(new MediaUpload(scene, video, 50L * 1024 * 1024 + 1)));
        assertThrows(BizException.class, () -> service.uploadImage(new MediaUpload(scene, video, 0)));
        assertThrows(BizException.class, () -> service.uploadImage(new MediaUpload(scene, container("M4A "), 20)));
        assertThrows(BizException.class, () -> service.uploadImage(new MediaUpload(scene, source("<svg></svg>"), 11)));
        var truncated = new MediaUpload(scene, source("0000ftypmp42"), 12);
        assertThrows(BizException.class, () -> service.uploadImage(truncated));
        assertThrows(BizException.class, () -> service.uploadImage(new MediaUpload(scene, video, 18)));
    }

    /** 构造包含主品牌、次版本及一个兼容品牌的 ftyp。 */
    private static ByteArrayResource container(String brand) {
        var header = ByteBuffer.allocate(20).putInt(20).put("ftyp".getBytes(StandardCharsets.US_ASCII));
        byte[] name = brand.getBytes(StandardCharsets.US_ASCII);
        return new ByteArrayResource(header.put(name).putInt(0).put(name).array());
    }

    /** 构造可重复读取的测试文件。 */
    private static ByteArrayResource source(String text) {
        return new ByteArrayResource(text.getBytes(StandardCharsets.US_ASCII));
    }
}
