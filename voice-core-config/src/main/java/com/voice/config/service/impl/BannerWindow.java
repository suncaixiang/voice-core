package com.voice.config.service.impl;

import com.voice.config.model.BannerItem;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Banner 是否到了展示时间。比较用的当前时间是 GMT+3。
 *
 * @author scx
 */
public final class BannerWindow {
    private BannerWindow() {
    }

    /**
     * 留下当前已经生效的记录。顺序和入参一致。
     *
     * @param rows 已启用的 Banner
     * @param now  当前时间，GMT+3
     * @return 开始时间已到且结束时间未到的记录
     */
    public static List<BannerItem> keep(List<BannerItem> rows, LocalDateTime now) {
        // 没有当前时间就无法判断展示窗口，不当成全部生效。
        if (rows == null || rows.isEmpty() || now == null) {
            return List.of();
        }
        List<BannerItem> open = new ArrayList<>();
        // 启用记录里未开始和已结束的仍在缓存中，这里按 GMT+3 再滤掉。
        for (BannerItem row : rows) {
            if (open(row.getStartAt(), row.getEndAt(), now)) {
                open.add(row);
            }
        }
        return open;
    }

    /**
     * 开始时间为空或已到，并且结束时间为空或未到。
     *
     * @param startAt 开始时间
     * @param endAt   结束时间
     * @param now     当前时间
     * @return 正在生效时为 true
     */
    public static boolean open(LocalDateTime startAt, LocalDateTime endAt, LocalDateTime now) {
        // 调用方没给当前时间时不展示，避免用本机时区误判。
        if (now == null) {
            return false;
        }
        // 还没到开始时间的不展示，即使已经启用。
        if (startAt != null && startAt.isAfter(now)) {
            return false;
        }
        // 不填结束时间表示一直展示到被停用；结束时间到了就不再出现。
        return endAt == null || endAt.isAfter(now);
    }
}
