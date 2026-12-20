package com.voice.room.service.impl;

import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomMemberView;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import jakarta.annotation.Resource;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 批量填充房间名单的用户资料，保留 Redis 角色和顺序。
 *
 * @author scx
 */
@org.springframework.stereotype.Component
class RoomMemberProfiles {
    /** 按名单批量查询展示资料。 */
    @Resource
    private UserAccountMapper accounts;
    /**
     * 仅批量查本页账号，保留脚本返回的顺序和同一时刻的版本。
     */
    List<RoomMemberView> load(List<RoomMemberView> page) {
        List<String> ids = page.stream().map(RoomMemberView::userId).toList();
        if (ids.isEmpty()) {
            return page;
        }
        Map<String, UserAccountDO> users = accounts.listMemberProfiles(ids).stream()
                .collect(Collectors.toMap(UserAccountDO::getUserId, Function.identity(), (left, right) -> left));
        // 批量查询不保证返回顺序，按 Redis 快照匹配资料，保留身份和进房顺序。
        return page.stream().map(row -> profile(row, users.get(row.userId()))).toList();
    }

    /**
     * 房主和管理员优先于游客标记。已注销账号不暴露资料。
     */
    private RoomMemberView profile(RoomMemberView row, UserAccountDO user) {
        if (user == null || AccountStatus.CANCELLED.matches(user.getStatus())) {
            return row;
        }
        RoomRole role = row.roomRole();
        // 脚本只标 MEMBER，游客身份在这里补。
        if (role == RoomRole.MEMBER && AccountType.GUEST.matches(user.getAccountType())) {
            role = RoomRole.GUEST;
        }
        return new RoomMemberView(row.userId(), user.getNickname(), user.getAvatarKey(), role, row.online(), row.joinTime());
    }
}
