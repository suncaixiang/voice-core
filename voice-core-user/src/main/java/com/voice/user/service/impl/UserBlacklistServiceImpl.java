package com.voice.user.service.impl;

import com.voice.common.api.CursorPages;
import com.voice.common.api.PageResult;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserBlacklistMapper;
import com.voice.user.dao.UserFollowMapper;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.UserBlacklistAction;
import com.voice.user.enums.UserFollowStatus;
import com.voice.user.model.BlacklistMember;
import com.voice.user.model.RelationState;
import com.voice.user.model.UserBlacklistChangedEvent;
import com.voice.user.service.UserBlacklistService;
import jakarta.annotation.Resource;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 以双方账号行锁串行化个人拉黑、解除和关系变更。
 *
 * @author scx
 */
@Service
public class UserBlacklistServiceImpl implements UserBlacklistService {
    /** 注销和关注共用的账号锁。 */
    @Resource
    private UserAccountMapper accounts;
    /** 有方向的拉黑记录。 */
    @Resource
    private UserBlacklistMapper blocks;
    /** 保留原关注时间和方向。 */
    @Resource
    private UserFollowMapper follows;
    /** 双方最后一次解禁时按原始关注记录恢复好友。 */
    @Resource
    private FriendshipWriter friendships;
    /** 有效关系计数。 */
    @Resource
    private RelationStatsSupport stats;
    /** 房间按方向处理，私信按双方整体权限处理。 */
    @Resource
    private ApplicationEventPublisher events;

    @Override
    @Transactional(transactionManager = "userTransactionManager", isolation = Isolation.READ_COMMITTED)
    public void add(String actor, String peer) {
        lockPair(actor, peer);
        if (!blocks.contains(actor, peer)) {
            blocks.add(actor, peer);
            changed(actor, peer, UserBlacklistAction.ADD);
        }
    }

    @Override
    @Transactional(transactionManager = "userTransactionManager", isolation = Isolation.READ_COMMITTED)
    public void remove(String actor, String peer) {
        lockPair(actor, peer);
        if (blocks.remove(actor, peer) > 0) {
            changed(actor, peer, UserBlacklistAction.REMOVE);
        }
    }

    /** 互拉的第二次操作不再修改关系，但两个房主各自的准入限制仍需生效。 */
    private void changed(String actor, String peer, UserBlacklistAction action) {
        boolean changed = !blocks.contains(peer, actor);
        if (changed) {
            if (action == UserBlacklistAction.ADD) {
                changeEdges(actor, peer, UserFollowStatus.ACTIVE, UserFollowStatus.BLOCKED, -1);
            } else {
                changeEdges(actor, peer, UserFollowStatus.BLOCKED, UserFollowStatus.ACTIVE, 1);
            }
        }
        events.publishEvent(new UserBlacklistChangedEvent(actor, peer, action, changed));
    }

    /** 先取得变化前的基数，再切换原始关注行。恢复时允许超过现行上限。 */
    private void changeEdges(String actor, String peer, UserFollowStatus before, UserFollowStatus after, int delta) {
        var sources = follows.sources(actor, peer, before);
        if (sources.isEmpty()) {
            return;
        }
        int outgoing = sources.contains(actor) ? delta : 0;
        int incoming = sources.contains(peer) ? delta : 0;
        int friendDelta = sources.size() == 2 ? delta : 0;
        var first = stats.countsForChange(actor, outgoing, incoming, friendDelta);
        var second = stats.countsForChange(peer, incoming, outgoing, friendDelta);
        if (follows.changeStatus(actor, peer, before, after) != sources.size()) {
            throw new IllegalStateException("个人拉黑关系变动行数不一致");
        }
        // 只有两条原关注一起切换才影响好友，单向关注不生成好友记录。
        if (friendDelta < 0) {
            friendships.remove(actor, peer);
        } else if (friendDelta > 0) {
            friendships.establish(actor, peer);
        }
        var now = AppClock.now();
        stats.saveCounts(actor, first, outgoing, incoming, friendDelta, now);
        stats.saveCounts(peer, second, incoming, outgoing, friendDelta, now);
    }

    @Override
    public PageResult<BlacklistMember> list(String actor, String cursor, Integer size) {
        int limit = CursorPages.size(size);
        var rows = blocks.page(actor, CursorPages.id(CursorPages.decode(cursor)), CursorPages.fetchSize(limit));
        var page = CursorPages.pageRows(rows, limit);
        return CursorPages.page(rows.size(), limit, page, BlacklistMember::created, BlacklistMember::id, page);
    }

    @Override
    public RelationState state(String actor, String peer) {
        var state = blocks.state(actor, peer);
        if (state == null) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return state;
    }

    @Override
    public boolean restricted(String actor, String peer) {
        return actor != null && !actor.equals(peer) && blocks.restricted(actor, peer);
    }

    @Override
    public Set<String> restrictedUsers(String viewer, Collection<String> ids) {
        if (viewer == null || ids.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(blocks.restrictedUsers(viewer, ids));
    }

    @Override
    public void requireInteraction(String actor, String peer) {
        if (restricted(actor, peer)) {
            throw new BizException(ErrorCode.INTERACTION_RESTRICTED);
        }
    }

    @Override
    public void lockInteraction(String actor, Collection<String> targets) {
        var ids = new TreeSet<>(targets);
        ids.add(actor);
        ids.forEach(accounts::lockRelationAccount);
        if (!restrictedUsers(actor, targets).isEmpty()) {
            throw new BizException(ErrorCode.INTERACTION_RESTRICTED);
        }
    }

    /** 与关注、注销保持相同加锁顺序，账号类型不影响拉黑。 */
    private void lockPair(String actor, String peer) {
        if (actor.equals(peer)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不能拉黑自己");
        }
        for (String id : new TreeSet<>(Set.of(actor, peer))) {
            var account = accounts.lockRelationAccount(id);
            if (account == null || AccountStatus.CANCELLED.matches(account.getStatus())) {
                throw new BizException(ErrorCode.NOT_FOUND);
            }
        }
    }
}
