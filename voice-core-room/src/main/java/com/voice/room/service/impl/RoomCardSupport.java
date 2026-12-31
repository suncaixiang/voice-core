package com.voice.room.service.impl;

import com.voice.user.service.UserBlacklistService;
import com.voice.config.service.CountryService;
import com.voice.room.service.RoomSettingService;
import com.voice.config.util.CountryFlags;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.model.RoomView;
import com.voice.room.util.RoomViews;
import com.voice.user.service.ProfileImageDisplayService;
import com.voice.user.service.MediaResourceService;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 首页、发现页、在线房间和关注列表共用的房间卡片。按页读取封面、国旗、在线人数和公开头像。
 *
 * @author scx
 */
@Component
class RoomCardSupport {
    /** 个人拉黑与双向互动权限。 */
    @jakarta.annotation.Resource
    private UserBlacklistService blacklist;

    /** 封面审核结果。 */
    private final MediaResourceService resources;
    /** 未通过审核时的默认封面。 */
    private final RoomSettingService settings;
    /** 已确认在房的成员快照。 */
    private final RoomSnapshots snapshots;
    /** 按用户号批量获取头像。 */
    private final ProfileImageDisplayService images;
    /** 复用客户端启用国家列表，后台换图后随国家缓存更新。 */
    private final CountryService countries;

    /** 列表读取不依赖进房会话，也不触发房间权限回填。 */
    RoomCardSupport(MediaResourceService resources, RoomSettingService settings,
                    RoomSnapshots snapshots, ProfileImageDisplayService images, CountryService countries) {
        this.resources = resources;
        this.settings = settings;
        this.snapshots = snapshots;
        this.images = images;
        this.countries = countries;
    }

    /** 只处理游标截取后的当前页，保持原排序，不查询用于判断下一页的额外房间。 */
    List<RoomView> list(List<? extends RoomInfoDO> rows, String viewer) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> roomNos = rows.stream().map(RoomInfoDO::getRoomNo).distinct().toList();
        Map<String, RoomOnlinePreview> previews = snapshots.previews(roomNos).stream()
                .collect(Collectors.toMap(RoomOnlinePreview::roomNo, Function.identity()));
        return list(rows, previews, viewer);
    }

    /** 在线列表直接使用筛选时的成员快照，避免二次读取时人数变成零或头像与人数不一致。 */
    List<RoomView> list(List<? extends RoomInfoDO> rows, Map<String, RoomOnlinePreview> previews, String viewer) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<RoomView> items = RoomViews.forApp(resources, settings, rows, viewer);
        Map<String, String> avatars = avatars(previews, viewer);
        // 整页只读取一次启用国家，避免每张卡片都访问缓存。停用国家和缺图均保留房间。
        CountryFlags flags = new CountryFlags(countries.enabled());
        for (RoomView item : items) {
            // Redis 和数据库均按业务号关联，不能按批量查询的返回位置匹配不同房间。
            RoomOnlinePreview preview = previews.get(item.getRoomNo());
            if (preview == null) {
                throw new IllegalStateException("房间在线快照缺失");
            }
            item.setCountryFlagKey(flags.key(item.getCountryCode()));
            item.setOnlineCount(preview.onlineCount());
            // 缺少公开头像时省略该图，不影响房间人数，也不返回成员身份。
            item.setOnlineAvatarKeys(preview.userIds().stream().map(avatars::get).filter(Objects::nonNull).toList());
        }
        return items;
    }

    /** 整页最多查询一次账号表，全部空房时不生成空的 IN 条件。 */
    private Map<String, String> avatars(Map<String, RoomOnlinePreview> previews, String viewer) {
        List<String> ids = previews.values().stream().flatMap(row -> row.userIds().stream()).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        var restricted = blacklist.restrictedUsers(viewer, ids);
        var visible = ids.stream().filter(id -> !restricted.contains(id)).toList();
        return visible.isEmpty() ? Map.of() : images.avatars(viewer, visible);
    }
}
