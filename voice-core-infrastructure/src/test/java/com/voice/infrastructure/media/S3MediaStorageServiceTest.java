package com.voice.infrastructure.media;

import com.voice.common.error.BizException;
import com.voice.infrastructure.media.model.MediaUpload;
import com.voice.infrastructure.media.model.StoredObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 图片按场景存储。不访问 AWS。
 *
 * @author scx
 */
class S3MediaStorageServiceTest {
    private static final byte[] JPEG = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00};

    @Test
    void avatarImageUsesAvatarDirectory() {
        MemoryStore store = new MemoryStore();
        StoredObject stored = service(store).uploadImage(upload(JPEG, ImageScene.AVATAR));
        assertTrue(stored.getObjectKey().startsWith("avatar/"));
        assertTrue(stored.getUrl().startsWith("https://dw9ce6vn4ihnf.cloudfront.net/avatar/"));
        assertEquals("image/jpeg", stored.getContentType());
        assertTrue(ImageScene.AVATAR.matches(stored.getObjectKey()));
        assertTrue(ImageScene.AVATAR.needsReview());
        assertTrue(ImageScene.BACKGROUND.needsReview());
        assertTrue(ImageScene.MOMENT.needsReview());
        assertTrue(ImageScene.ROOM_COVER.needsReview());
        assertFalse(ImageScene.ADMIN.needsReview());
        assertEquals(1, store.keys.size());
    }

    @Test
    void backgroundAndMomentUseTheirDirectories() {
        MemoryStore store = new MemoryStore();
        assertTrue(service(store).uploadImage(upload(JPEG, ImageScene.BACKGROUND)).getObjectKey().startsWith("background/"));
        assertTrue(service(store).uploadImage(upload(JPEG, ImageScene.MOMENT)).getObjectKey().startsWith("moment/"));
        assertTrue(service(store).uploadImage(upload(JPEG, ImageScene.ROOM_COVER)).getObjectKey().startsWith("room-cover/"));
        StoredObject admin = service(store).uploadImage(upload(JPEG, ImageScene.ADMIN));
        assertTrue(admin.getObjectKey().startsWith("admin/"));
        assertTrue(ImageScene.ADMIN.matches(admin.getObjectKey()));
    }

    @Test
    void heicIsStoredAsImage() {
        byte[] heic = new byte[]{0, 0, 0, 24, 'f', 't', 'y', 'p', 'h', 'e', 'i', 'c'};
        StoredObject stored = service(new MemoryStore()).uploadImage(upload(heic, ImageScene.AVATAR));
        assertEquals("image/heic", stored.getContentType());
        assertTrue(stored.getObjectKey().endsWith(".heic"));
        assertTrue(ImageScene.AVATAR.matches(stored.getObjectKey()));
    }

    @Test
    void plainTextIsRejected() {
        MemoryStore store = new MemoryStore();
        BizException ex = assertThrows(BizException.class, () -> service(store).uploadImage(upload("hello".getBytes(), ImageScene.AVATAR)));
        assertEquals("图片类型不支持", ex.getMessage());
        assertTrue(store.keys.isEmpty());
    }

    @Test
    void missingSceneIsRejected() {
        MemoryStore store = new MemoryStore();
        BizException ex = assertThrows(BizException.class, () -> service(store).uploadImage(upload(JPEG, null)));
        assertEquals("图片场景不正确", ex.getMessage());
        assertTrue(store.keys.isEmpty());
    }

    @Test
    void blankKeyHasNoPublicUrl() {
        S3MediaStorageService service = service(new MemoryStore());
        assertNull(service.publicUrl(null));
        assertNull(service.publicUrl("  "));
    }

    @Test
    void missingStoreDoesNotPass() {
        S3MediaStorageService service = service(null);
        BizException ex = assertThrows(BizException.class, () -> service.uploadImage(upload(JPEG, ImageScene.AVATAR)));
        assertEquals("对象存储配置不可用", ex.getMessage());
    }

    private static S3MediaStorageService service(ObjectStore store) {
        MediaStorageProperties properties = new MediaStorageProperties();
        properties.setCloudfrontDomain("https://dw9ce6vn4ihnf.cloudfront.net/");
        return new S3MediaStorageService(store, properties);
    }

    private static MediaUpload upload(byte[] content, ImageScene scene) {
        return new MediaUpload(scene, content);
    }

    private static final class MemoryStore implements ObjectStore {
        private final List<String> keys = new ArrayList<>();

        @Override
        public void putStream(String key, org.springframework.core.io.InputStreamSource source,
                              long size, String contentType) {
            if (keys.contains(key)) {
                throw new IllegalStateException("overwrite");
            }
            keys.add(key);
        }

        @Override
        public void delete(String key) {
            keys.remove(key);
        }

        @Override
        public boolean exists(String key) {
            return keys.contains(key);
        }
    }
}
