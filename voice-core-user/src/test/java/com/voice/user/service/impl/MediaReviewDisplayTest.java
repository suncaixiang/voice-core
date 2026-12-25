package com.voice.user.service.impl;

import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.model.ProfileImageRow;
import com.voice.user.enums.ImageReviewStatus;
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
        account.setId(1L);
        account.setUserId("10000001");
        account.setGender("FEMALE");
        when(accounts.lockImages(account.getUserId())).thenReturn(account);
        when(changes.findUserId(7L)).thenReturn(account.getUserId());
    }

    /** 临时拒绝一张不提前遮挡作者的预览，整帖完成时才替换。 */
    @Test
    void previewEndsWithPostReview() {
        var rows = new MomentRowSupport();
        ReflectionTestUtils.setField(rows, "userSettings", settings);
        when(settings.defaultImage(ImageScene.MOMENT, null)).thenReturn("default");
        var post = new UserMomentDO();
        post.setUserId("10000001");
        post.setId(4L);
        post.setStatus("PENDING");
        var image = new UserMomentImageDO();
        image.setMomentId(4L);
        image.setObjectKey("original");
        image.setStatus("REJECTED");
        var own = MomentRowSupport.previews(List.of(post), "10000001");
        assertEquals("original", rows.imageViews(List.of(image), own).getFirst().getObjectKey());
        verifyNoInteractions(settings);
        var others = MomentRowSupport.previews(List.of(post), "10000002");
        assertEquals("default", rows.imageViews(List.of(image), others).getFirst().getObjectKey());
        post.setStatus("COMPLETED");
        var completed = MomentRowSupport.previews(List.of(post), "10000001");
        assertEquals("default", rows.imageViews(List.of(image), completed).getFirst().getObjectKey());
    }

    /** 背景待审只给本人提供原图和编辑键，拒绝后不再返回原始键。 */
    @Test
    void backgroundChangesArePrivateUntilApproved() {
        var display = new ProfileImageDisplayServiceImpl();
        ReflectionTestUtils.setField(display, "settings", settings);
        ReflectionTestUtils.setField(display, "changes", changes);
        var row = new ProfileImageRow();
        row.setScene("BACKGROUND");
        row.setObjectKey("new");
        row.setResourceStatus("REVIEWING");
        when(changes.currentImages("me")).thenReturn(List.of(row));
        when(settings.defaultImage(ImageScene.BACKGROUND, "FEMALE")).thenReturn("default");
        var other = display.profile("other", "me", "FEMALE", null, "old").background();
        assertEquals("old", other.displayKey());
        assertNull(other.objectKey());
        assertNull(other.reviewStatus());
        verifyNoInteractions(changes);
        var own = display.profile("me", "me", "FEMALE", null, "old").background();
        assertEquals("new", own.displayKey());
        assertEquals("new", own.objectKey());
        assertEquals(ImageReviewStatus.PENDING, own.reviewStatus());
        row.setResourceStatus("REJECTED");
        var denied = display.profile("me", "me", "FEMALE", null, null).background();
        assertEquals("default", denied.displayKey());
        assertNull(denied.objectKey());
        assertEquals(ImageReviewStatus.REJECTED, denied.reviewStatus());
        assertEquals("default", display.profile("other", "me", "FEMALE", null, null).background().displayKey());
    }

    /** 换图只绑定审核单，不覆盖当前仍可展示的公开图。 */
    @Test
    void submissionKeepsPublicImageAndBindsReview() {
        var writer = new ProfileImageWriter();
        var profiles = new AccountProfileWriter(accounts, null, mock(SensitiveWordService.class), null, writer, null);
        ReflectionTestUtils.setField(writer, "accounts", accounts);
        var reviews = mock(MediaReviewService.class);
        var applications = mock(MediaChangeService.class);
        ReflectionTestUtils.setField(writer, "mediaReviews", reviews);
        ReflectionTestUtils.setField(writer, "mediaChanges", applications);
        ReflectionTestUtils.setField(writer, "mediaResources", resources);
        String key = "avatar/20261216/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png";
        MediaResourceDO image = new MediaResourceDO();
        image.setObjectKey(key);
        account.setAvatarKey("old");
        when(resources.find(ImageScene.AVATAR, key)).thenReturn(image);
        when(reviews.open(image)).thenReturn(7L);
        var request = new CompleteProfileCommand("Alice", null, key, null, "MALE", "2000-01-01", null);
        account.setStatus("NORMAL");
        when(accounts.lockProfile(account.getUserId())).thenReturn(account);
        when(accounts.updateProfile(org.mockito.ArgumentMatchers.eq(account.getUserId()), any())).thenReturn(1);
        profiles.updateProfile(account.getUserId(), request);
        verify(accounts, never()).updateAvatarKey(org.mockito.ArgumentMatchers.anyLong(), any());
        verify(applications).submit(account.getUserId(), ImageScene.AVATAR, image, "old", 7L);
        verify(reviews).runMachine(List.of(7L));
    }

    /** 机审通过后先展示原图。人工拒绝时撤回，申请到此才结束。 */
    @Test
    void avatarCanBeWithdrawnByHuman() {
        MediaChangeRequestDO row = application("AVATAR");
        service.complete(new MediaReviewDecision(7L, 8L, true, "original", null));
        verify(accounts).updateAvatarKey(1L, "original");
        verify(changes, never()).finish(row);
        assertEquals("REVIEWING", row.getStatus());
        account.setAvatarKey("original");
        service.complete(new MediaReviewDecision(7L, 8L, false, "original", 9L));
        verify(accounts).updateAvatarKey(1L, null);
        assertEquals("REJECTED", row.getStatus());
        verify(changes).finish(row);
    }

    /** 背景图没配默认图时明确清空。机审拒绝后人工仍能恢复原图。 */
    @Test
    void backgroundMayBeRestoredAfterMachineRejection() {
        MediaChangeRequestDO row = application("BACKGROUND");
        account.setBackgroundKey("old");
        service.complete(new MediaReviewDecision(7L, 8L, false, "original", null));
        verify(accounts).updateBackgroundKey(1L, null);
        service.complete(new MediaReviewDecision(7L, 8L, true, "original", 9L));
        verify(accounts).updateBackgroundKey(1L, "original");
        assertEquals("PASSED", row.getStatus());
    }

    /** 人工与机审一致时仅关闭申请，避免再次改写同一张头像。 */
    @Test
    void sameApprovalClosesApplicationWithoutRewritingProfile() {
        MediaChangeRequestDO row = application("AVATAR");
        account.setAvatarKey("original");
        service.complete(new MediaReviewDecision(7L, 8L, true, "original", 9L));
        verify(accounts, never()).updateAvatarKey(1L, "original");
        assertEquals("PASSED", row.getStatus());
    }

    /** 新图待审期间，之前的机审通过图仍可被人工撤回，但绝不能覆盖新图。 */
    @Test
    void revocationOnlyRemovesThePreviousPublicImage() {
        var old = application("BACKGROUND");
        when(changes.latestId(account.getUserId(), "BACKGROUND")).thenReturn(6L);
        account.setBackgroundKey("original");
        service.complete(new MediaReviewDecision(7L, 8L, false, "original", 9L));
        verify(accounts).updateBackgroundKey(1L, null);
        verify(changes).finish(old);
        verify(changes, never()).listReviewing(any(), any());
    }

    /** 换图保留已公开申请，释放中间待审图。主动清除也要取消最后一条人工结论的展示。 */
    @Test
    void retainsOnlyThePublicFallbackAndClearsFinishedImages() {
        var published = application("AVATAR");
        published.setResourceId(8L);
        var pending = new MediaChangeRequestDO();
        pending.setObjectKey("pending");
        pending.setResourceId(9L);
        when(changes.listReviewing(account.getUserId(), "AVATAR")).thenReturn(List.of(published, pending));
        var replacement = new MediaResourceDO();
        replacement.setObjectKey("new");
        replacement.setId(10L);
        service.submit(account.getUserId(), ImageScene.AVATAR, replacement, "original", 11L);
        verify(resources, never()).markUploaded(8L);
        verify(resources).markUploaded(9L);
        assertEquals("CANCELLED", pending.getStatus());
        assertEquals("REVIEWING", published.getStatus());
        when(changes.listReviewing(account.getUserId(), "AVATAR")).thenReturn(List.of());
        service.cancelOpen(account.getUserId(), ImageScene.AVATAR);
        verify(changes).clearFinished(5L);
    }

    /** 用户取消或重提后，旧单不能改动已绑定其他申请的资源。 */
    @Test
    void supersededReviewNeverWritesImage() {
        service.complete(new MediaReviewDecision(7L, 8L, true, "original", null));
        assertThrows(BizException.class, () -> service.complete(new MediaReviewDecision(7L, 8L, false, "original", 9L)));
        verifyNoInteractions(resources, settings);
        verify(accounts, never()).updateAvatarKey(1L, "original");
    }

    /** 相同结论返回锁内原状态，房间据此判断是否需要广播。 */
    @Test
    void sameDecisionDoesNotWriteTwice() {
        var mapper = mock(MediaResourceMapper.class);
        var images = new MediaResourceServiceImpl();
        ReflectionTestUtils.setField(images, "resources", mapper);
        var image = new MediaResourceDO();
        image.setStatus("REJECTED");
        when(mapper.lock(8L)).thenReturn(image);
        when(mapper.applyReview(8L, "REJECTED", "PASSED")).thenReturn(1);
        assertEquals(com.voice.user.enums.MediaResourceStatus.REJECTED, images.complete(8L, true));
        assertEquals(com.voice.user.enums.MediaResourceStatus.PASSED, images.complete(8L, true));
        verify(mapper).applyReview(8L, "REJECTED", "PASSED");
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
        row.setId(5L);
        row.setUserId(account.getUserId());
        when(changes.latestId(account.getUserId(), scene)).thenReturn(5L);
        row.setScene(scene);
        row.setObjectKey("original");
        row.setStatus("REVIEWING");
        when(changes.lockReviewing(7L, 8L)).thenReturn(row);
        return row;
    }
}
