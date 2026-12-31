package com.voice.room.service.impl;

import com.voice.common.api.CursorPages;
import com.voice.common.api.PageResult;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.common.text.CursorCodec;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.model.RoomListQuery;
import com.voice.room.model.RoomView;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 随机展示当前有人的房间。首屏随机选起点，翻页沿同一顺序绕行一圈，页内打乱展示。
 *
 * @author scx
 */
@Component
class OnlineRoomListSupport {
    /** 集中超时或解散时，限制单次请求补查的批数。 */
    private static final int MAX_BATCHES = 5;
    /** 七位房间号的取值上界，不含该值。 */
    private static final long ROOM_NO_LIMIT = 10_000_000L;
    /** 按房间号读取已确认成员快照。 */
    private final RoomOnlineIndex onlineIndex;
    /** 批量复核未解散的房间。 */
    private final RoomInfoMapper rooms;
    /** 与普通房间列表共用的卡片转换。 */
    private final RoomCardSupport cards;

    /** 房间状态和卡片展示均使用同一份在线快照。 */
    OnlineRoomListSupport(RoomOnlineIndex onlineIndex, RoomInfoMapper rooms, RoomCardSupport cards) {
        this.onlineIndex = onlineIndex;
        this.rooms = rooms;
        this.cards = cards;
    }

    /** 过滤失效候选并多取一间有效房，避免因有人退房或解散而提前结束翻页。 */
    PageResult<RoomView> list(RoomListQuery query) {
        int size = CursorPages.size(query == null ? null : query.getSize());
        CursorCodec.Cursor cursor = decode(query == null ? null : query.getCursor());
        String start = cursor == null ? "" : roomNo(-cursor.millis() - 1);
        String after = cursor == null ? "" : roomNo(cursor.id());
        return collect(size, start, after, query == null ? null : query.getViewerUserId());
    }

    /** 按游标顺序补足本页，只有最终返回时才打乱顺序。 */
    private PageResult<RoomView> collect(int size, String first, String previous, String viewer) {
        int limit = CursorPages.fetchSize(size);
        String start = first;
        String after = previous;
        List<RoomInfoDO> page = new ArrayList<>(size);
        Map<String, RoomOnlinePreview> previews = LinkedHashMap.newLinkedHashMap(size);
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            List<RoomOnlinePreview> rows = onlineIndex.onlineRooms(start, after, limit);
            start = roundStart(start, rows);
            Map<String, RoomInfoDO> active = activeRooms(rows, viewer);
            for (RoomOnlinePreview row : rows) {
                RoomInfoDO room = active.get(row.roomNo());
                if (room != null && page.size() == size) {
                    // 多读的第一间有效房留给下一页，游标不能跟着展示顺序打乱。
                    return result(page, previews, viewer, encode(start, after));
                }
                if (room != null) {
                    page.add(room);
                    previews.put(row.roomNo(), row);
                }
                after = row.roomNo();
            }
            if (rows.size() < limit) {
                return result(page, previews, viewer, null);
            }
        }
        // 达到扫描上限时保留最后检查的位置，避免反复访问同一批失效房间。
        return result(page, previews, viewer, encode(start, after));
    }

    /** 只用第一批的首个房间号作为起点。即使它已过期也保留其位置，避免绕回时重复。 */
    private static String roundStart(String start, List<RoomOnlinePreview> rows) {
        return start.isEmpty() && !rows.isEmpty() ? rows.getFirst().roomNo() : start;
    }

    /** 只查有有效成员的房间，不能因没有可见头像就排除该房间。 */
    private Map<String, RoomInfoDO> activeRooms(List<RoomOnlinePreview> rows, String viewer) {
        var roomNos = rows.stream().filter(row -> row.onlineCount() > 0).map(RoomOnlinePreview::roomNo).toList();
        if (roomNos.isEmpty()) {
            return Map.of();
        }
        return rooms.listActiveByRoomNos(viewer, roomNos).stream()
                .collect(Collectors.toMap(RoomInfoDO::getRoomNo, Function.identity()));
    }

    /** 首屏能装下全部房间时也要随机展示。只为本页装配封面、国旗和头像。 */
    private PageResult<RoomView> result(List<RoomInfoDO> page, Map<String, RoomOnlinePreview> previews, String viewer, String next) {
        Collections.shuffle(page, ThreadLocalRandom.current());
        return new PageResult<>(cards.list(page, previews, viewer), next);
    }

    /** 时间位用负值记录随机起点，数字位记录最后扫描的房间，区分其他列表的游标。 */
    private static String encode(String start, String after) {
        var position = Instant.ofEpochMilli(-1 - Long.parseLong(start));
        return CursorCodec.encode(LocalDateTime.ofInstant(position, AppClock.ZONE), Long.parseLong(after));
    }

    /** 限制游标两端为合法七位房间号，避免其他列表游标改变读取区间。 */
    private static CursorCodec.Cursor decode(String value) {
        var cursor = CursorPages.decode(value);
        if (cursor != null && (cursor.millis() >= 0 || cursor.millis() < -ROOM_NO_LIMIT
                || cursor.id() < 0 || cursor.id() >= ROOM_NO_LIMIT)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "分页游标不正确");
        }
        return cursor;
    }

    /** 业务关联始终用七位字符串，恢复游标时补齐前导零。 */
    private static String roomNo(long value) {
        return String.format(Locale.ROOT, "%07d", value);
    }
}
