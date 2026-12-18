package com.voice.user.util;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.service.MediaResourceService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 运营图必须是后台场景且已入库。
 *
 * @author scx
 */
class AdminImagesTest {
    /** 合法的运营图对象键。 */
    private static final String KEY = "admin/20261215/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb.jpg";

    @Test
    void uploadedAdminKeyPasses() {
        MediaResourceService resources = mock(MediaResourceService.class);
        when(resources.find(ImageScene.ADMIN, KEY)).thenReturn(new MediaResourceDO());
        assertEquals(KEY, AdminImages.requireUploaded(resources, KEY, "图不正确"));
    }

    @Test
    void otherSceneIsRejected() {
        MediaResourceService resources = mock(MediaResourceService.class);
        BizException ex = assertThrows(BizException.class,
                () -> AdminImages.requireUploaded(resources, "avatar/20261215/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.jpg",
                        "图不正确"));
        assertEquals(ErrorCode.BAD_REQUEST, ex.errorCode());
        assertEquals("图不正确", ex.getMessage());
    }

    @Test
    void missingResourceIsRejected() {
        MediaResourceService resources = mock(MediaResourceService.class);
        when(resources.find(ImageScene.ADMIN, KEY)).thenReturn(null);
        BizException ex = assertThrows(BizException.class,
                () -> AdminImages.requireUploaded(resources, KEY, "图不正确"));
        assertEquals(ErrorCode.BAD_REQUEST, ex.errorCode());
    }
}
