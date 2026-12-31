package com.voice.room.service.impl;

import com.voice.common.api.CursorPages;
import com.voice.common.api.PageResult;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.common.text.CursorCodec;
import com.voice.room.dao.RoomFollowMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.model.RoomFollowerView;
import com.voice.room.model.RoomFollowingRow;
import com.voice.room.model.RoomListQuery;
import com.voice.room.model.RoomView;
import com.voice.room.service.RoomFollowService;
import com.voice.room.util.RoomFilters;
import com.voice.room.util.RoomLookups;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 关注、取关、我关注的房间和房间关注人。边存 7 位房间号。
 *
 * @author scx
 */
@Service
public class RoomFollowServiceImpl implements RoomFollowService {
    /** 房主个人拉黑及房间名单准入。 */
    @jakarta.annotation.Resource
    private RoomBlacklistStore admission;

    /** 关注边。 */
    @Resource
    private RoomFollowMapper follows;
    /** 房间资料。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 关注人账号。 */
    @Resource
    private UserAccountMapper accounts;
    /** 关注列表与首页共用房间卡片，分页仍按关注时间。 */
    @Resource
    private RoomCardSupport cards;

    /**
     * 资料完成的普通用户才能新关注。封禁单独拒绝。
     */
    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void follow(String userId, String roomNo) {
        UserAccountDO account = requireFollower(userId);
        RoomInfoDO room = RoomLookups.requireActiveRoom(rooms, roomNo);
        // 已经关注过就直接成功，不刷新关注时间，也不再插一条边。
        if (follows.get(account.getUserId(), room.getRoomNo()) != null) {
            return;
        }
        try {
            follows.insertEdge(account.getUserId(), room.getRoomNo(), AppClock.now());
        } catch (DuplicateKeyException ignored) {
            // 并发下已关注，当幂等成功。
        }
    }

    /**
     * 房间不存在也成功。已解散仍删边。
     */
    @Override
    public void unfollow(String userId, String roomNo) {
        String id = RoomLookups.requireUserId(userId);
        // 房间号空白时没有可删的边。房间不存在仍继续删，已解散的边也要清掉。
        RoomFilters.requireText(roomNo);
        follows.deleteByPair(id, roomNo.strip());
    }

    /**
     * 只出未解散的房间。游标用关注边的时间和主键。
     */
    @Override
    public PageResult<RoomView> listFollowing(String userId, RoomListQuery query) {
        // 关注列表按登录用户号查，空号不能扫出别人的关注。
        RoomFilters.requireText(userId);
        int pageSize = CursorPages.size(query == null ? null : query.getSize());
        CursorCodec.Cursor cursor = CursorPages.decode(query == null ? null : query.getCursor());
        // 第一页没有游标，从最新的关注边开始。
        List<RoomFollowingRow> rows = follows.listFollowing(userId.strip(), CursorPages.time(cursor),
                CursorPages.id(cursor), CursorPages.fetchSize(pageSize));
        List<RoomFollowingRow> page = CursorPages.pageRows(rows, pageSize);
        List<RoomView> items = cards.list(page, userId);
        return CursorPages.page(rows.size(), pageSize, page, RoomFollowingRow::getFollowedAt, RoomFollowingRow::getFollowId,
                items);
    }

    /**
     * 房间必须仍有效。关注人排除已注销。
     */
    @Override
    public PageResult<RoomFollowerView> listFollowers(String roomNo, RoomListQuery query) {
        RoomInfoDO room = RoomLookups.requireActiveRoom(rooms, roomNo);
        int pageSize = CursorPages.size(query.getSize());
        CursorCodec.Cursor cursor = CursorPages.decode(query.getCursor());
        String viewer = RoomLookups.requireUserId(query.getViewerUserId());
        if (admission.blocked(room.getRoomNo(), viewer)) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        // 第一页没有游标，从最新的关注人开始。
        List<RoomFollowerView> rows = follows.listFollowers(viewer, room.getRoomNo(), CursorPages.time(cursor),
                CursorPages.id(cursor), CursorPages.fetchSize(pageSize));
        List<RoomFollowerView> page = CursorPages.pageRows(rows, pageSize);
        return CursorPages.page(rows.size(), pageSize, page, RoomFollowerView::getFollowedAt, RoomFollowerView::getFollowId,
                page);
    }

    /**
     * 区分账号封禁、游客限制和资料未完成，便于客户端分别提示。
     *
     * @param userId 8 位用户号
     * @return 可关注的账号
     */
    private UserAccountDO requireFollower(String userId) {
        UserAccountDO account = RoomLookups.lockAccount(accounts, userId);
        // 封禁要单独返回 40301，不能和资料未完成混成同一个错误。
        if (AccountStatus.BANNED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.BANNED);
        }
        if (!AccountType.REGULAR.matches(account.getAccountType())) {
            throw new BizException(ErrorCode.GUEST_RESTRICTED);
        }
        if (!AccountStatus.NORMAL.matches(account.getStatus())) {
            throw new BizException(ErrorCode.PROFILE_INCOMPLETE);
        }
        return account;
    }
}
