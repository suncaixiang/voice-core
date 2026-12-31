package com.voice.user.service.impl;

import com.voice.user.service.UserBlacklistService;
import com.voice.common.api.CursorPages;
import com.voice.common.api.PageResult;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.common.text.CursorCodec;
import com.voice.config.service.CountryService;
import com.voice.config.util.CountryFlags;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.UserRelationStatus;
import com.voice.user.manager.PresenceStore;
import com.voice.user.manager.PresenceStore.OnlineEntry;
import com.voice.user.model.OnlineUserView;
import com.voice.user.util.Ages;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 全站在线用户列表。按稳定的上线顺序读取候选，批量补齐公开资料并判断是否展示关注按钮。
 *
 * @author scx
 */
@Component
public class OnlineUserListSupport {
    /** 个人双向限制。 */
    @jakarta.annotation.Resource
    private UserBlacklistService blacklist;

    /** 失效连接集中出现时限制单次工作量，未读完的位置由下一页继续。 */
    private static final int MAX_BATCHES = 5;
    /** 沿用通用游标，时间位固定为纪元，数字位保存上线序号。 */
    private static final LocalDateTime EPOCH = LocalDateTime.ofInstant(Instant.EPOCH, AppClock.ZONE);
    /** 只查询允许展示的账号字段。 */
    @Resource
    private UserAccountMapper accounts;
    /** 本页双向关注关系。 */
    @Resource
    private RelationListSupport relations;
    /** 资料国旗与房间列表复用启用国家缓存。 */
    @Resource
    private CountryService countries;

    /** 只在多读到可见用户后确定还有下一页，达到补查上限时保留扫描位置。 */
    PageResult<OnlineUserView> list(PresenceStore store, String viewer, String viewerStatus, String cursor, Integer size) {
        int pageSize = CursorPages.size(size);
        // 多留一个位置给查看人，正常情况下只需读一批。
        int limit = Math.max(32, CursorPages.fetchSize(pageSize) + 1);
        Long before = position(cursor);
        List<UserAccountDO> page = new ArrayList<>(pageSize);
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            List<OnlineEntry> rows = store.recentOnline(before, limit);
            Map<String, UserAccountDO> profiles = profiles(rows, viewer);
            for (OnlineEntry entry : rows) {
                UserAccountDO profile = profiles.get(entry.userId());
                // 发现下一位可见用户时停在上一条，不能跳过这个用户。
                if (profile != null && page.size() == pageSize) {
                    return result(viewer, viewerStatus, page, CursorCodec.encode(EPOCH, before));
                }
                if (profile != null) {
                    page.add(profile);
                }
                before = entry.sequence();
            }
            if (rows.size() < limit) {
                return result(viewer, viewerStatus, page, null);
            }
        }
        // 连续多批都无法填满时也推进游标，避免重复查询同一批失效账号。
        return result(viewer, viewerStatus, page, CursorCodec.encode(EPOCH, before));
    }

    /** 禁止将时间分页类接口的游标或非正序号解释为在线列表位置。 */
    private static Long position(String cursor) {
        var decoded = CursorPages.decode(cursor);
        if (decoded != null && (decoded.millis() != 0 || decoded.id() <= 0)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "分页游标不正确");
        }
        return CursorPages.id(decoded);
    }

    /** 排除自己和过期位置，按用户号索引资料，不依赖数据库返回顺序。 */
    private Map<String, UserAccountDO> profiles(List<OnlineEntry> rows, String viewer) {
        var ids = rows.stream().map(OnlineEntry::userId)
                .filter(id -> !id.isEmpty() && !id.equals(viewer)).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        var restricted = blacklist.restrictedUsers(viewer, ids);
        return accounts.listOnlineProfiles(ids).stream()
                .filter(row -> !restricted.contains(row.getUserId()))
                .collect(Collectors.toMap(UserAccountDO::getUserId, Function.identity()));
    }

    /** 只给最终展示的一页加载关注关系和国旗。账号的完整出生日期不对外返回。 */
    private PageResult<OnlineUserView> result(String viewer, String viewerStatus, List<UserAccountDO> page, String next) {
        if (page.isEmpty()) {
            return new PageResult<>(List.of(), next);
        }
        // 登录过滤器已核验查看人。资料未完成时本页均不能关注，省去一次关系查询。
        Map<String, UserRelationStatus> statuses = AccountStatus.NORMAL.matches(viewerStatus)
                ? relations.relations(viewer, page.stream().map(UserAccountDO::getUserId).toList()) : Map.of();
        var flags = new CountryFlags(countries.enabled());
        var today = AppClock.today();
        var items = page.stream().map(user -> new OnlineUserView(user.getUserId(), user.getNickname(),
                user.getAvatarKey(), user.getGender(), Ages.years(user.getBirthDate(), today),
                user.getCountryCode(), flags.key(user.getCountryCode()),
                RelationListSupport.followable(viewer, viewerStatus, user, statuses.get(user.getUserId())))).toList();
        return new PageResult<>(items, next);
    }
}
