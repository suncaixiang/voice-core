package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.user.dao.UserRedDotMapper;
import com.voice.user.dataobject.UserRedDotDO;
import com.voice.user.enums.RedDotType;
import com.voice.user.model.RedDotSnapshot;
import com.voice.user.service.RedDotService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 红点版本只增不减。已读不能超过最新版本。
 *
 * @author scx
 */
@Service
public class RedDotServiceImpl implements RedDotService {
    /** 红点行。 */
    @Resource
    private UserRedDotMapper redDots;

    /**
     * 最新版本加一。
     */
    @Override
    public RedDotSnapshot markUnread(String userId, RedDotType type) {
        RedDotType required = requireType(type);
        redDots.bumpLatest(userId, required.name(), AppClock.now());
        return get(userId, required);
    }

    /**
     * requested 大于 latest 时拒绝。没有这一行且 requested 为 0 时视为已读成功。
     */
    @Override
    public RedDotSnapshot markRead(String userId, RedDotType type, long readVersion) {
        RedDotType required = requireType(type);
        // 版本只增不减，负数没有对应的未读。
        if (readVersion < 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "已读版本不正确");
        }
        RedDotSnapshot current = get(userId, required);
        // 已读不能超前于最新版本，否则未读数会变成负数。
        if (readVersion > current.getLatestVersion()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "已读版本不能超过最新版本");
        }
        // 从未有过红点时不必插一行 0，读出来仍是已读。
        if (current.getLatestVersion() == 0 && current.getReadVersion() == 0) {
            return current;
        }
        redDots.markRead(userId, required.name(), readVersion, AppClock.now());
        return get(userId, required);
    }

    /**
     * 没有这一行时返回版本 0。
     */
    @Override
    public RedDotSnapshot get(String userId, RedDotType type) {
        RedDotType required = requireType(type);
        UserRedDotDO row = redDots.getByUserAndType(userId, required.name());
        // 没有这一行按版本 0，不在查询时插入。
        if (row == null) {
            return RedDotSnapshot.of(required, 0L, 0L);
        }
        return RedDotSnapshot.of(required, version(row.getLatestVersion()), version(row.getReadVersion()));
    }

    /**
     * 三类都返回，缺的补 0。
     */
    @Override
    public List<RedDotSnapshot> list(String userId) {
        Map<RedDotType, RedDotSnapshot> byType = new ConcurrentHashMap<>();
        for (UserRedDotDO row : redDots.listByUserId(userId)) {
            RedDotType type = RedDotType.of(row.getRedDotType());
            // 库里的类型对不上枚举时丢掉，避免把脏值展示成红点。
            if (type == null) {
                continue;
            }
            byType.put(type, RedDotSnapshot.of(type, version(row.getLatestVersion()), version(row.getReadVersion())));
        }
        List<RedDotSnapshot> items = new ArrayList<>(RedDotType.values().length);
        // 库里缺的类型补 0，关注、粉丝、好友都要返回。
        for (RedDotType type : RedDotType.values()) {
            items.add(byType.getOrDefault(type, RedDotSnapshot.of(type, 0L, 0L)));
        }
        return items;
    }

    private static RedDotType requireType(RedDotType type) {
        // 三类红点都必须明确，空类型无法落库。
        if (type == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "红点类型不正确");
        }
        return type;
    }

    private static long version(Long value) {
        return value == null ? 0L : value;
    }
}
