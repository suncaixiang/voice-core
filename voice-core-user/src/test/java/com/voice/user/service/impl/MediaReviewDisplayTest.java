package com.voice.user.service.impl;

import org.springframework.context.ApplicationEventPublisher;
import com.voice.user.dao.MediaReviewRecordMapper;
import com.voice.user.model.CoverReviewed;
import com.voice.common.error.BizException;
import com.voice.config.service.SensitiveWordService;
import com.voice.config.service.UserSettingService;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dao.MediaChangeRequestMapper;
import com.voice.user.dao.MediaResourceMapper;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.MediaChangeRequestDO;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentImageDO;
import com.voice.user.model.MediaReviewDecision;
import com.voice.user.model.command.CompleteProfileCommand;
import com.voice.user.service.MediaChangeService;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.MediaReviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证换图、动态及资源的展示结果，覆盖人工改判和旧申请迟到。
 *
 * @author scx
 */
class MediaReviewDisplayTest {
    /** 运营设置。 */
    private final UserSettingService settings = mock(UserSettingService.class);
    /** 账号图片列。 */
    private final UserAccountMapper accounts = mock(UserAccountMapper.class);
    /** 审核单对应的申请。 */
    private final MediaChangeRequestMapper changes = mock(MediaChangeRequestMapper.class);
    /** 资源状态。 */
    private final MediaResourceService resources = mock(MediaResourceService.class);
    /** 头像和背景图共用的业务实现。 */
    private final MediaChangeServiceImpl service = new MediaChangeServiceImpl();
    /** 当前用户。 */
    private final UserAccountDO account = new UserAccountDO();

    /** 模拟同一账号提交的换图申请。 */
    @BeforeEach
    void prepare() {
        ReflectionTestUtils.setField(service, "accounts", accounts);
        ReflectionTestUtils.setField(service, "changes", changes);
        ReflectionTestUtils.setField(service, "resources", resources);
        ReflectionTestUtils.setField(service, "userSettings", settings);
        account.setId(1L);
        account.setUserId("10000001");
        account.setGender("FEMALE");
        when(accounts.lockImages(account.getUserId())).thenReturn(account);
        when(changes.findUserId(7L)).thenReturn(account.getUserId());
    }

    /** 换图提交当次就隐藏旧图，首次完善性别时按本次提交值选择默认图。 */
    @Test
    void submissionReturnsDefaultAndBindsReview() {
        var writer = new ProfileImageWriter();
        var profiles = new AccountProfileWriter(accounts, null, mock(SensitiveWordService.class), null, writer, null);
        ReflectionTestUtils.setField(writer, "accounts", accounts);
        var reviews = mock(MediaReviewService.class);
        var applications = mock(MediaChangeService.class);
        ReflectionTestUtils.setField(writer, "mediaReviews", reviews);
        ReflectionTestUtils.setField(writer, "mediaChanges", applications);
        ReflectionTestUtils.setField(writer, "mediaResources", resources);
        ReflectionTestUtils.setField(writer, "userSettings", settings);
        String key = "avatar/20261216/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png";
        MediaResourceDO image = new MediaResourceDO();
        image.setObjectKey(key);
        account.setAvatarKey("old");
        when(resources.find(ImageScene.AVATAR, key)).thenReturn(image);
        when(reviews.open(image)).thenReturn(7L);
        when(settings.defaultImage(ImageScene.AVATAR, "MALE")).thenReturn("default");
        var request = new CompleteProfileCommand("Alice", null, key, null, "MALE", "2000-01-01", null);
        account.setStatus("NORMAL");
        when(accounts.lockProfile(account.getUserId())).thenReturn(account);
        when(accounts.updateProfile(org.mockito.ArgumentMatchers.eq(account.getUserId()), any())).thenReturn(1);
        profiles.updateProfile(account.getUserId(), request);
        verify(accounts).updateAvatarKey(1L, "default");
        verify(applications).submit(account.getUserId(), ImageScene.AVATAR, image, "old", 7L);
        verify(reviews).runMachine(List.of(7L));
    }

    /** 机审通过后先展示原图。人工拒绝时撤回，申请到此才结束。 */
    @Test
    void avatarCanBeWithdrawnByHuman() {
        MediaChangeRequestDO row = application("AVATAR");
        when(settings.defaultImage(ImageScene.AVATAR, "FEMALE")).thenReturn("default");
        service.complete(new MediaReviewDecision(7L, 8L, true, false));
        verify(accounts).updateAvatarKey(1L, "original");
        verify(changes, never()).finish(row);
        assertEquals("REVIEWING", row.getStatus());
        account.setAvatarKey("original");
        service.complete(new MediaReviewDecision(7L, 8L, false, true));
        verify(accounts).updateAvatarKey(1L, "default");
        assertEquals("REJECTED", row.getStatus());
        verify(changes).finish(row);
    }

    /** 背景图没配默认图时明确清空。机审拒绝后人工仍能恢复原图。 */
    @Test
    void backgroundMayBeRestoredAfterMachineRejection() {
        MediaChangeRequestDO row = application("BACKGROUND");
        account.setBackgroundKey("old");
        service.complete(new MediaReviewDecision(7L, 8L, false, false));
        verify(accounts).updateBackgroundKey(1L, null);
        service.complete(new MediaReviewDecision(7L, 8L, true, true));
        verify(accounts).updateBackgroundKey(1L, "original");
        assertEquals("PASSED", row.getStatus());
    }

    /** 人工与机审一致时仅关闭申请，避免再次改写同一张头像。 */
    @Test
    void sameApprovalClosesApplicationWithoutRewritingProfile() {
        MediaChangeRequestDO row = application("AVATAR");
        account.setAvatarKey("original");
        service.complete(new MediaReviewDecision(7L, 8L, true, true));
        verify(accounts, never()).updateAvatarKey(1L, "original");
        assertEquals("PASSED", row.getStatus());
    }

    /** 用户取消或重提后，旧单不能改动已绑定其他申请的资源。 */
    @Test
    void supersededReviewNeverWritesImage() {
        service.complete(new MediaReviewDecision(7L, 8L, true, false));
        assertThrows(BizException.class, () -> service.complete(new MediaReviewDecision(7L, 8L, false, true)));
        verifyNoInteractions(resources, settings);
        verify(accounts, never()).updateAvatarKey(1L, "original");
    }

    /** 人工改判当前封面时传递审核人，重复写入同一结论不触发通知。 */
    @Test
    void coverReviewKeepsReviewer() {
        var mapper = mock(MediaResourceMapper.class);
        when(mapper.applyReview(org.mockito.ArgumentMatchers.anyLong(), any(), any())).thenReturn(1);
        var reviews = mock(MediaReviewRecordMapper.class);
        var events = mock(ApplicationEventPublisher.class);
        var images = new MediaResourceServiceImpl();
        ReflectionTestUtils.setField(images, "resources", mapper);
        ReflectionTestUtils.setField(images, "reviews", reviews);
        ReflectionTestUtils.setField(images, "events", events);
        var image = new MediaResourceDO();
        image.setId(8L);
        image.setScene("ROOM_COVER");
        image.setObjectKey("cover");
        image.setStatus("REJECTED");
        when(mapper.lock(8L)).thenReturn(image);
        when(reviews.reviewer(8L)).thenReturn(9L);
        images.complete(8L, true);
        images.complete(8L, true);
        verify(events).publishEvent(new CoverReviewed("cover", "REJECTED", "PASSED", 9L));
        org.mockito.Mockito.verifyNoMoreInteractions(events);
    }

    /** 人工可以双向纠正资源状态，待上传资源不能直接放行。 */
    @Test
    void resourceAllowsCorrectionButNotUnboundUpload() {
        var mapper = mock(MediaResourceMapper.class);
        when(mapper.applyReview(org.mockito.ArgumentMatchers.anyLong(), any(), any())).thenReturn(1);
        var images = new MediaResourceServiceImpl();
        ReflectionTestUtils.setField(images, "resources", mapper);
        var image = new MediaResourceDO();
        when(mapper.lock(8L)).thenReturn(image);
        image.setStatus("UPLOADED");
        assertThrows(BizException.class, () -> images.complete(8L, true));
        image.setStatus("REVIEWING");
        images.complete(8L, true);
        assertEquals("PASSED", image.getStatus());
        images.complete(8L, false);
        assertEquals("REJECTED", image.getStatus());
        images.complete(8L, true);
        assertEquals("PASSED", image.getStatus());
        assertThrows(BizException.class, () -> images.markReviewing(8L, ImageScene.AVATAR));
    }

    /** 动态每张图独立判断，待审、拒绝及异常状态都不返回原始对象键。 */
    @Test
    void momentOnlyReturnsApprovedOriginals() {
        var rows = new MomentRowSupport();
        ReflectionTestUtils.setField(rows, "userSettings", settings);
        var image = new UserMomentImageDO();
        image.setObjectKey("original");
        image.setStatus("PASSED");
        assertEquals("original", rows.imageViews(List.of(image)).getFirst().getObjectKey());
        verify(settings, org.mockito.Mockito.never()).defaultImage(ImageScene.MOMENT, null);
        image.setStatus("PENDING");
        assertNull(rows.imageViews(List.of(image, image)).getFirst().getObjectKey());
        verify(settings).defaultImage(ImageScene.MOMENT, null);
        when(settings.defaultImage(ImageScene.MOMENT, null)).thenReturn("default");
        for (String status : List.of("PENDING", "REJECTED", "UNKNOWN", "PASSED")) {
            image.setStatus(status);
            var view = rows.imageViews(List.of(image)).getFirst();
            assertEquals("PASSED".equals(status) ? "original" : "default", view.getObjectKey());
            assertEquals(status, view.getStatus());
        }
    }

    /** 构造当前有效的换图申请。 */
    private MediaChangeRequestDO application(String scene) {
        MediaChangeRequestDO row = new MediaChangeRequestDO();
        row.setScene(scene);
        row.setObjectKey("original");
        row.setStatus("REVIEWING");
        when(changes.lockReviewing(7L, 8L)).thenReturn(row);
        return row;
    }
}
