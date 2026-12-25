package com.voice.user.service;

import com.voice.infrastructure.media.ImageScene;
import com.voice.infrastructure.media.model.MediaUpload;
import com.voice.infrastructure.media.model.StoredObject;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.model.RoomCoverImage;

import java.util.List;

/**
 * 统一记录媒体资源，管理审核状态。
 *
 * @author scx
 */
public interface MediaResourceService {
    /** 按场景统一上传并登记资源。 */
    StoredObject upload(MediaUpload upload);

    /** 注册时转存已下载的平台头像，固定为头像场景并直接公开。 */
    String importPlatformAvatar(byte[] content);

    /**
     * 把已上传的资源改为审核中。重复领取时拒绝提交。
     *
     * @param resourceId 资源主键
     * @param scene 上传资源所属场景
     */
    void markReviewing(long resourceId, ImageScene scene);

    /**
     * 取消人工尚未定案的换图申请时释放资源。
     *
     * @param resourceId 资源主键
     */
    void markUploaded(long resourceId);

    /**
     * 按场景和对象键取资源。
     *
     * @param scene     场景
     * @param objectKey 对象键
     * @return 资源，没有时为空
     */
    MediaResourceDO find(ImageScene scene, String objectKey);

    /**
     * 按场景和一批对象键取资源。空列表返回空。
     *
     * @param scene      场景
     * @param objectKeys 对象键
     * @return 找到的资源
     */
    List<MediaResourceDO> list(ImageScene scene, List<String> objectKeys);

    /** 按当前封面对象键批量取提交人和仍可公开的回退图。 */
    List<RoomCoverImage> listCovers(List<String> objectKeys);

    /**
     * 审核结束。通过改为 PASSED，拒绝改为 REJECTED。已经是目标状态时不改。人工可以覆盖机审结论。
     *
     * @param resourceId 资源主键
     * @param passed     是否通过
     * @return 加锁时的资源状态，用于判断公开展示是否变化
     */
    MediaResourceStatus complete(long resourceId, boolean passed);
}
