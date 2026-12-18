package com.voice.room.util;

import com.voice.room.service.RoomSettingService;
import com.voice.infrastructure.media.ImageScene;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.model.RoomView;
import com.voice.user.dataobject.MediaResourceDO;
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
        Map<String, MediaResourceDO> covers = covers(resources, rows);
        List<RoomView> items = new ArrayList<>(rows.size());
        String fallback = null;
        boolean loaded = false;
        for (RoomInfoDO row : rows) {
            // 代建时可能未上传封面。空键不能传给资源索引，也无需为此读取默认配置。
            if (row.getCoverKey() == null || row.getCoverKey().isBlank()) {
                items.add(of(row, null));
                continue;
            }
            String key = RoomFilters.passedCover(covers.get(row.getCoverKey()));
            if (key == null) {
                // 默认图未配置时也只查一次，不能回退到库中未通过的原图。
                if (!loaded) {
                    fallback = settings.cached().getDefaultRoomCoverKey();
                    loaded = true;
                }
                key = fallback;
            }
            items.add(of(row, key));
        }
        return items;
    }

    /**
     * 本页封面一次查出，避免循环查库。
     *
     * @param resources 封面资源
     * @param rows      本页房间
     * @return 对象键到资源
     */
    private static Map<String, MediaResourceDO> covers(MediaResourceService resources, List<? extends RoomInfoDO> rows) {
        List<String> keys = new ArrayList<>();
        for (RoomInfoDO row : rows) {
            // 没封面的房间不用去资源表查，空键对不上资源。
            if (row.getCoverKey() != null && !row.getCoverKey().isBlank()) {
                keys.add(row.getCoverKey());
            }
        }
        Map<String, MediaResourceDO> result = new ConcurrentHashMap<>();
        // 本页封面一次放进 Map，后面按对象键取，不再逐条查库。
        for (MediaResourceDO resource : resources.list(ImageScene.ROOM_COVER, keys)) {
            result.put(resource.getObjectKey(), resource);
        }
        return result;
    }

    /**
     * 组装一间房的基础资料。
     *
     * @param row      房间行
     * @param coverKey 给客户端的封面键。未过审时使用配置的默认图
     * @return 展示
     */
    public static RoomView of(RoomInfoDO row, String coverKey) {
        RoomView view = row.clone(RoomView.class);
        // 必须覆盖原始封面，即使审核结果为空也不能回退到库中的对象键。
        view.setCoverKey(coverKey);
        return view;
    }
}
