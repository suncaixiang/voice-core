package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.media.ImageScene;
import com.voice.infrastructure.media.MediaStorageService;
import com.voice.infrastructure.media.model.MediaUpload;
import com.voice.infrastructure.media.model.StoredObject;
import com.voice.user.dao.MediaResourceMapper;
import com.voice.user.dataobject.MediaResourceDO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 统一上传服务的资源登记、初始状态和写入失败回归。
 *
 * @author scx
 */
class MediaResourceUploadTest {
    /** 仅模拟数据库写入。 */
    private final MediaResourceMapper mapper = mock(MediaResourceMapper.class);
    /** 替代实际对象存储。 */
    private final MediaStorageService storage = mock(MediaStorageService.class);
    /** 两端共用的资源服务。 */
    private final MediaResourceServiceImpl service = new MediaResourceServiceImpl();

    /** 使用真实的状态判定和字段转换。 */
    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(service, "storage", storage);
        ReflectionTestUtils.setField(service, "resources", mapper);
    }

    /** 所有场景共用上传流程，只按场景确定初始状态。 */
    @ParameterizedTest
    @EnumSource(ImageScene.class)
    void storesAndRegistersOnce(ImageScene scene) {
        var upload = new MediaUpload(scene, new byte[32]);
        var stored = new StoredObject();
        stored.setContentType("image/png");
        stored.setObjectKey(scene.directory() + "/example.png");
        when(storage.uploadImage(upload)).thenReturn(stored);
        assertSame(stored, service.upload(upload));
        verify(storage).uploadImage(upload);
        var row = ArgumentCaptor.forClass(MediaResourceDO.class);
        verify(mapper).insert(row.capture());
        assertEquals(scene.name(), row.getValue().getScene());
        assertEquals(stored.getObjectKey(), row.getValue().getObjectKey());
        assertEquals("image/png", row.getValue().getContentType());
        assertEquals(32, row.getValue().getByteSize());
        assertEquals(scene.needsReview() ? "UPLOADED" : "PASSED", row.getValue().getStatus());
    }

    /** 缺少上传参数时不能写入文件。 */
    @Test
    void rejectsMissingUpload() {
        assertEquals(ErrorCode.BAD_REQUEST, assertThrows(BizException.class, () -> service.upload(null)).errorCode());
        verifyNoInteractions(storage, mapper);
    }

    /** 免审场景不能进入审核队列，包含旧版仍为已上传状态的反馈。 */
    @ParameterizedTest
    @EnumSource(value = ImageScene.class, names = {"ADMIN", "FEEDBACK", "LOGIN_FEEDBACK", "REPORT"})
    void skipsReviewForExemptScenes(ImageScene scene) {
        assertThrows(BizException.class, () -> service.markReviewing(8L, scene));
        verifyNoInteractions(mapper);
    }

    /** 按场景和主键领取待审资源，避免误领其他场景的文件。 */
    @Test
    void startsReviewOnlyForMatchingScene() {
        when(mapper.startReview(8L, "AVATAR")).thenReturn(1);
        service.markReviewing(8L, ImageScene.AVATAR);
        verify(mapper).startReview(8L, "AVATAR");
    }

    /** 第三方注册头像需要直接展示，不能沿用 App 换头像时的待提交状态。 */
    @Test
    void importedAvatarRemainsPublished() {
        var stored = new StoredObject();
        stored.setObjectKey("avatar/example.png");
        when(storage.uploadImage(any())).thenReturn(stored);
        assertEquals(stored.getObjectKey(), service.importPlatformAvatar(new byte[8]));
        var row = ArgumentCaptor.forClass(MediaResourceDO.class);
        verify(mapper).insert(row.capture());
        assertEquals("AVATAR", row.getValue().getScene());
        assertEquals("PASSED", row.getValue().getStatus());
    }

    /** 存储失败时不能产生空资源记录。 */
    @Test
    void storageFailureSkipsRegistration() {
        var upload = new MediaUpload(ImageScene.FEEDBACK, new byte[32]);
        when(storage.uploadImage(upload)).thenThrow(new IllegalStateException("写入失败"));
        assertThrows(IllegalStateException.class, () -> service.upload(upload));
        verifyNoInteractions(mapper);
    }
}
