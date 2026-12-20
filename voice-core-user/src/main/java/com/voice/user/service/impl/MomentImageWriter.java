package com.voice.user.service.impl;

import com.voice.user.dao.UserMomentImageMapper;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import jakarta.annotation.Resource;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Component;
import java.util.Map;
import java.util.Comparator;
import java.util.stream.Collectors;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.dataobject.UserMomentImageDO;
import com.voice.user.enums.MomentImageStatus;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.MediaReviewService;
import java.util.ArrayList;

/**
 * 在发布事务内按资源主键顺序占用动态图，保留客户端排序。
 *
 * @author scx
 */
@Component
class MomentImageWriter {
    /** 图片绑定和已使用资源查询。 */
    @Resource
    private UserMomentImageMapper images;
    /** 按场景批量预查上传资源。 */
    @Resource
    private MediaResourceService resources;
    /** 独占资源、建单并登记提交后机审。 */
    @Resource
    private MediaReviewService reviews;

    /**
     * 校验对象键属于动态场景、尚未绑定，然后打开审核。
     */
    void bind(long momentId, List<String> objectKeys, LocalDateTime now) {
        if (objectKeys.stream().anyMatch(key -> !ImageScene.MOMENT.matches(key))) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片不正确");
        }
        List<MediaResourceDO> batch = resources.list(ImageScene.MOMENT, objectKeys);
        Map<String, Integer> positions = positions(objectKeys, batch);
        List<Long> reviewIds = new ArrayList<>(batch.size());
        // 重叠资源一律按主键升序条件占用。任何一张冲突，整单事务回滚。
        for (MediaResourceDO resource : batch.stream().sorted(Comparator.comparing(MediaResourceDO::getId)).toList()) {
            long reviewId = reviews.open(resource);
            UserMomentImageDO image = new UserMomentImageDO();
            image.setMomentId(momentId);
            image.setResourceId(resource.getId());
            image.setObjectKey(resource.getObjectKey());
            image.setSort(positions.get(resource.getObjectKey()));
            image.setStatus(MomentImageStatus.PENDING.name());
            image.setCreated(now);
            images.insert(image);
            reviewIds.add(reviewId);
        }
        reviews.runMachine(reviewIds);
    }

    /** 仅对非空批次查询绑定，按提交顺序检查错误并保存展示位置。 */
    private Map<String, Integer> positions(List<String> keys, List<MediaResourceDO> batch) {
        var indexed = batch.stream().collect(Collectors.toMap(MediaResourceDO::getObjectKey, row -> row));
        List<Long> used = batch.isEmpty() ? List.of()
                : images.boundResources(batch.stream().map(MediaResourceDO::getId).toList());
        Map<String, Integer> result = java.util.LinkedHashMap.newLinkedHashMap(keys.size());
        for (String key : keys) {
            var resource = indexed.get(key);
            if (resource == null || !MediaResourceStatus.UPLOADED.matches(resource.getStatus())) {
                throw new BizException(ErrorCode.BAD_REQUEST, "图片不正确");
            }
            if (used.contains(resource.getId())) {
                throw new BizException(ErrorCode.BAD_REQUEST, "图片已被使用");
            }
            result.put(key, result.size());
        }
        return result;
    }
}
