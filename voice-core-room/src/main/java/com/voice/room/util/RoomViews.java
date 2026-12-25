package com.voice.room.util;

import com.voice.room.service.RoomSettingService;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.model.RoomView;
import com.voice.user.model.RoomCoverImage;
import com.voice.user.enums.ImageReviewStatus;
import com.voice.user.service.MediaResourceService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 房间资料和封面展示。在线人数及头像由客户端卡片组装时按页补齐。
 *
 * @author scx
 */
public final class RoomViews {
    private RoomViews() {
    }

    /** 房间列表和关注列表共用同一套封面展示规则，每页最多读取一次默认图。 */
    public static List<RoomView> forApp(MediaResourceService resources, RoomSettingService settings,
                                        List<? extends RoomInfoDO> rows) {
        return forApp(resources, settings, rows, null);
    }

    /** 待审原图只对实际提交人可见，公开广播和举报快照始终不传查看人。 */
    public static List<RoomView> forApp(MediaResourceService resources, RoomSettingService settings,
                                        List<? extends RoomInfoDO> rows, String viewer) {
        Map<String, RoomCoverImage> covers = covers(resources, rows);
        List<RoomView> items = new ArrayList<>(rows.size());
        String fallback = null;
        boolean loaded = false;
        for (RoomInfoDO row : rows) {
            var view = visible(row, covers, viewer);
            if (view.getCoverKey() == null) {
                // 默认图未配置时也只查一次，不能回退到库中未通过的原图。
                if (!loaded) {
                    fallback = settings.cached().getDefaultRoomCoverKey();
                    loaded = true;
                }
                view.setCoverKey(fallback);
            }
            items.add(view);
        }
        return items;
    }

    /** 只向提交人返回待审的原图和编辑键。公开回退图也要复核，防止人工撤回后继续展示。 */
    private static RoomView visible(RoomInfoDO row, Map<String, RoomCoverImage> covers, String viewer) {
        var cover = row.getCoverKey() == null ? null : covers.get(row.getCoverKey());
        if (cover == null) {
            return of(row, null);
        }
        var status = ImageReviewStatus.fromResource(cover.getStatus().name());
        boolean submitter = viewer != null && viewer.equals(cover.getSubmitter());
        boolean preview = submitter && status == ImageReviewStatus.PENDING;
        var view = of(row, preview ? cover.getObjectKey() : cover.publicKey());
        if (preview || status == ImageReviewStatus.PASSED) {
            view.setDetailCoverKey(cover.getObjectKey());
        }
        view.setCoverReviewStatus(submitter ? status : null);
        return view;
    }

    /**
     * 本页封面一次查出，避免循环查库。
     *
     * @param resources 封面资源
     * @param rows      本页房间
     * @return 对象键到资源
     */
    private static Map<String, RoomCoverImage> covers(MediaResourceService resources, List<? extends RoomInfoDO> rows) {
        List<String> keys = new ArrayList<>();
        for (RoomInfoDO row : rows) {
            // 没封面的房间不用去资源表查，空键对不上资源。
            if (row.getCoverKey() != null && !row.getCoverKey().isBlank()) {
                keys.add(row.getCoverKey());
            }
        }
        Map<String, RoomCoverImage> result = new ConcurrentHashMap<>();
        // 本页封面一次放进 Map，后面按对象键取，不再逐条查库。
        for (RoomCoverImage resource : resources.listCovers(keys)) {
            result.put(resource.getObjectKey(), resource);
        }
        return result;
    }

    /**
     * 组装一间房的基础资料。
     *
     * @param row      房间行
     * @param coverKey 当前查看人可见的封面键
     * @return 展示
     */
    public static RoomView of(RoomInfoDO row, String coverKey) {
        RoomView view = row.clone(RoomView.class);
        // 必须覆盖原始封面，即使审核结果为空也不能回退到库中的对象键。
        view.setCoverKey(coverKey);
        return view;
    }
}
