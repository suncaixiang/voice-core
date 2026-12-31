package com.voice.room.service.impl;

import com.voice.room.enums.RoomEventType;
import com.voice.common.api.CursorPages;
import com.voice.common.api.PageResult;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dao.RoomBlacklistMapper;
import com.voice.room.dataobject.RoomBlacklistDO;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomOperationType;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.model.view.RoomBlacklistView;
import com.voice.room.service.RoomBlacklistService;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 管理房间黑名单。
 *
 * @author scx
 */
@Service
public class RoomBlacklistServiceImpl implements RoomBlacklistService {
    /** 拉黑管理员同时撤权。 */
    @Resource
    private RoomBlockAdminRemoval adminRemoval;
    /** 原房间会话清理。 */
    @jakarta.annotation.Resource
    private RoomRemovalService removals;
    /** 复核操作权限。 */
    @Resource
    private RoomAccessPolicy access;
    /** 记录变更。 */
    @Resource
    private RoomOperationLogService history;
    /** 黑名单关系。 */
    @Resource
    private RoomBlacklistMapper blocks;
    /** 在线状态和头像快照。 */
    @Resource
    private RoomSnapshots snapshots;
    /** 准入缓存。 */
    @Resource
    private RoomBlacklistStore cache;
    /** 成员资料。 */
    @Resource
    private UserAccountMapper accounts;

    /** 拉黑在房成员，房主可以同时撤销管理员。 */
    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void add(RoomSessionCommand operator, String user) {
        RoomInfoDO row = access.lockManagedRoom(operator);
        String room = row.getRoomNo();
        String actor = operator.userId();
        if (actor.equals(user) || row.getOwnerUserId().equals(user)) {
            throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
        }
        if (blocks.contains(room, user)) {
            return;
        }
        if (!snapshots.online(room, user)) {
            throw new BizException(ErrorCode.TARGET_USER_UNAVAILABLE);
        }
        adminRemoval.revoke(row, actor, user);
        blocks.add(room, user, actor);
        // 先让进房脚本等待缓存回填，再绑定当前会话。等待期间已切房时回滚本次变更。
        cache.invalidate(room);
        String sid = snapshots.onlineSession(room, user);
        if (sid == null) {
            throw new BizException(ErrorCode.TARGET_USER_UNAVAILABLE);
        }
        removals.enqueue(room, user, sid, RoomEventType.ROOM_BLACKLISTED);
        history.record(row, actor, RoomOperationType.ADD_BLACKLIST,
                null, Map.of("userId", user));
    }

    /** 解除拉黑，不恢复管理员或原会话。 */
    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void remove(RoomSessionCommand operator, String user) {
        RoomInfoDO row = access.lockManagedRoom(operator);
        String room = row.getRoomNo();
        removals.finishPending(room, user);
        if (blocks.remove(room, user) > 0) {
            cache.invalidate(room);
            history.record(row, operator.userId(), RoomOperationType.REMOVE_BLACKLIST, Map.of("userId", user), null);
        }
    }

    /** 按拉黑记录倒序分页，批量获取被拉黑者资料。 */
    @Override
    public PageResult<RoomBlacklistView> list(RoomSessionCommand operator, String cursor, Integer size) {
        access.requireManagedRoom(operator);
        int limit = CursorPages.size(size);
        var rows = blocks.page(operator.roomNo(), CursorPages.id(CursorPages.decode(cursor)), CursorPages.fetchSize(limit));
        var page = CursorPages.pageRows(rows, limit);
        if (page.isEmpty()) {
            return new PageResult<>(java.util.List.of(), null);
        }
        var users = accounts.listRoomProfiles(page.stream().map(RoomBlacklistDO::getUserId).toList()).stream()
                .collect(java.util.stream.Collectors.toMap(UserAccountDO::getUserId, user -> user));
        var items = page.stream().map(row -> {
            var profile = users.get(row.getUserId());
            return new RoomBlacklistView(row.getUserId(), profile == null ? null : profile.getNickname(),
                    profile == null ? null : profile.getAvatarKey());
        }).toList();
        return CursorPages.page(rows.size(), limit, page, RoomBlacklistDO::getCreated, RoomBlacklistDO::getId, items);
    }
}
