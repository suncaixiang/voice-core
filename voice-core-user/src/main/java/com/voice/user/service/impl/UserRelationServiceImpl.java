package com.voice.user.service.impl;

import com.voice.user.service.UserBlacklistService;
import com.voice.common.api.CursorPages;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.common.text.CursorCodec;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserFollowMapper;
import com.voice.user.dao.UserFriendMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserFollowDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.RedDotType;
import com.voice.user.enums.UserRelationStatus;
import com.voice.user.model.FriendListRow;
import com.voice.user.model.RedDotSnapshot;
import com.voice.user.model.RelationListQuery;
import com.voice.user.model.RelationListResult;
import com.voice.user.model.RelationMember;
import com.voice.user.model.UserStatisticsView;
import com.voice.user.service.RedDotService;
import com.voice.user.service.UserRelationService;
import jakarta.annotation.Resource;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 关注、取关、移除粉丝、名单和统计校准。关注和取关在同一事务写边、流水和数量，关注再写红点和出站帧。
 *
 * @author scx
 */
@Service
public class UserRelationServiceImpl implements UserRelationService {
    /** 个人双向限制。 */
    @jakarta.annotation.Resource
    private UserBlacklistService blacklist;

    /** 双方校验后按明确的关注方向写入。 */
    @Resource
    private RelationWriter writer;
    /** 包含首次执行在内，数据库锁冲突最多尝试三次。 */
    private static final int MAX_LOCK_ATTEMPTS = 3;

    /** 关注边。 */
    @Resource
    private UserFollowMapper follows;
    /** 已确认互关的本人好友名单。 */
    @Resource
    private UserFriendMapper friends;

    /** 关注数、粉丝数、好友数。 */
    @Resource
    private RelationStatsSupport stats;
    /** 账号。 */
    @Resource
    private UserAccountMapper accounts;

    /** 三类红点。关注时写入，名单接口读取。 */
    @Resource
    private RedDotService redDots;

    /** 名单组装。 */
    @Resource
    private RelationListSupport lists;
    /** 关系变更和统计校准的事务。 */
    @Resource
    private PlatformTransactionManager transactionManager;

    @Override
    public void follow(String fromUserId, String targetUserId) {
        // 关注自己进事务前拦住，避免无意义加锁。
        if (sameUserId(fromUserId, targetUserId)) {
            throw new BizException(ErrorCode.CANNOT_FOLLOW_SELF);
        }
        // 发起者是关注人，边是 from -> to。
        inRelationTransaction(() -> {
            var actor = requireFollower(accountByUserId(fromUserId));
            var target = requireFollowTarget(accountByUserId(targetUserId));
            // 账号状态可能在等待锁期间变化，按发起人和目标各自的错误码复核。
            var pair = lockPair(actor.getUserId(), target.getUserId());
            blacklist.requireInteraction(actor.getUserId(), target.getUserId());
            writer.follow(requireFollower(pair.actor()), requireFollowTarget(pair.target()));
        });
    }

    @Override
    public void unfollow(String fromUserId, String targetUserId) {
        // 发起者是关注人。没有边也成功，不在这里先查。
        inRelationTransaction(() -> {
            String actor = requirePresent(accountByUserId(fromUserId)).getUserId();
            String target = requireAccount(accountByUserId(targetUserId)).getUserId();
            if (actor.equals(target)) {
                return;
            }
            var pair = lockPair(actor, target);
            blacklist.requireInteraction(actor, target);
            writer.remove(requirePresent(pair.actor()).getUserId(), requireAccount(pair.target()).getUserId());
        });
    }

    /**
     * 移除粉丝。删的是对方指向自己的边。
     */
    @Override
    public void removeFollower(String fromUserId, String targetUserId) {
        // 不能把自己当粉丝移除。
        if (sameUserId(fromUserId, targetUserId)) {
            throw new BizException(ErrorCode.CANNOT_FOLLOW_SELF);
        }
        // 入参是被关注人、粉丝。changeRelation 的 from 必须是关注人，所以对调。
        // actorIsFollower=false：发起者是被关注人，粉丝已注销仍可删边。
        inRelationTransaction(() -> {
            // 保持先检查原粉丝的顺序。允许清理已注销的粉丝，操作者必须仍存在。
            String fan = requireAccount(accountByUserId(targetUserId)).getUserId();
            String actor = requirePresent(accountByUserId(fromUserId)).getUserId();
            var pair = lockPair(actor, fan);
            blacklist.requireInteraction(actor, fan);
            writer.remove(requireAccount(pair.target()).getUserId(), requirePresent(pair.actor()).getUserId());
        });
    }

    /**
     * 登录者看对方当前关系。对方不存在或已注销当用户不存在。
     *
     * @param fromUserId 登录者 8 位用户号
     * @param targetUserId  对方 8 位用户号
     * @return 无、已关注、被关注或好友
     */
    @Override
    public UserRelationStatus relation(String fromUserId, String targetUserId) {
        UserAccountDO target = requireVisible(targetUserId);
        // 没有边时按无关系，不单独再查一次 countPair。
        return lists.relations(fromUserId, List.of(target.getUserId())).getOrDefault(target.getUserId(), UserRelationStatus.NONE);
    }

    /**
     * 登录者看一批人的当前关系。空集合返回空表。两边边一次查出。
     *
     * @param fromUserId 登录者 8 位用户号
     * @param peerIds       对方 8 位用户号
     * @return 用户号到关系
     */
    @Override
    public Map<String, UserRelationStatus> batchRelation(String fromUserId, Collection<String> peerIds) {
        return lists.relations(fromUserId, peerIds);
    }

    /**
     * 本人关注名单。按关注时间倒序，带关注红点。排除已注销。
     *
     * @param query 本人 8 位用户号、可选关键词、游标和条数
     * @return 本页和关注红点
     */
    @Override
    public RelationListResult listFollowing(RelationListQuery query) {
        RedDotSnapshot snapshot = redDots.get(query.getUserId(), RedDotType.FOLLOWING);
        CursorCodec.Cursor cursor = CursorPages.decode(query.getCursor());
        int size = CursorPages.size(query.getSize());
        List<UserFollowDO> rows = follows.listFollowing(query.getUserId(), query.getKeyword(),
                CursorPages.time(cursor), CursorPages.id(cursor), CursorPages.fetchSize(size));
        return paged(query.getUserId(), rows, size, snapshot, UserFollowDO::getFollowingId);
    }

    /**
     * 本人粉丝名单。按关注时间倒序，带粉丝红点。排除已注销。
     *
     * @param query 本人 8 位用户号、可选关键词、游标和条数
     * @return 本页和粉丝红点
     */
    @Override
    public RelationListResult listFollower(RelationListQuery query) {
        RedDotSnapshot snapshot = redDots.get(query.getUserId(), RedDotType.FOLLOWER);
        CursorCodec.Cursor cursor = CursorPages.decode(query.getCursor());
        int size = CursorPages.size(query.getSize());
        List<UserFollowDO> rows = follows.listFollower(query.getUserId(), query.getKeyword(),
                CursorPages.time(cursor), CursorPages.id(cursor), CursorPages.fetchSize(size));
        return paged(query.getUserId(), rows, size, snapshot, UserFollowDO::getFollowerId);
    }

    /**
     * 互相关注的好友名单。按较晚的关注时间倒序，带好友红点。排除已注销。
     *
     * @param query 本人 8 位用户号、可选关键词、游标和条数
     * @return 本页和好友红点
     */
    @Override
    public RelationListResult listFriend(RelationListQuery query) {
        RedDotSnapshot snapshot = redDots.get(query.getUserId(), RedDotType.FRIEND);
        CursorCodec.Cursor cursor = CursorPages.decode(query.getCursor());
        int size = CursorPages.size(query.getSize());
        var rows = friends.listFriend(query.getUserId(), query.getKeyword(),
                CursorPages.time(cursor), CursorPages.id(cursor), CursorPages.fetchSize(size));
        // 原好友游标使用两条关注中更大的编号，不能替换成新表自增主键。
        var page = CursorPages.pageRows(rows, size);
        var items = page.stream().map(FriendListRow::member).toList();
        return RelationListResult.of(CursorPages.page(rows.size(), size, page, FriendListRow::friendAt,
                FriendListRow::sortFollowId, items), snapshot);
    }

    /**
     * 三个数量。没有统计行时按 0，不插入。
     *
     * @param userId 8 位用户号
     * @return 关注数、粉丝数、好友数
     */
    @Override
    public UserStatisticsView statistics(String userId) {
        // 没有统计行按 0 展示。这里插入 0 行没有意义，写数量时才会建行。
        return stats.statistics(userId);
    }

    /**
     * 批量取三个数量。空用户号丢掉；没有统计行的用户号不出现。
     *
     * @param userIds 8 位用户号
     * @return 用户号到统计
     */
    @Override
    public Map<String, UserStatisticsView> batchStatistics(Collection<String> userIds) {
        return stats.batchStatistics(userIds);
    }

    /**
     * 持有账号锁后，按有效关注和好友名单校准三列。
     */
    @Override
    public void recalculate(String userId) {
        inRelationTransaction(() -> {
            // 锁不到账号说明用户号已经不在，不必再校准统计。
            if (accounts.lockRelationAccount(userId) != null) {
                stats.recalculate(userId, AppClock.now());
            }
        });
    }

    /**
     * 从 afterId 之后取一小批账号重算。禁止一次加载全表。没有数据时返回空。
     *
     * @param afterId 上一批最后一个主键。从头扫时传 0
     * @param limit   本批条数
     * @return 本批最后一个主键
     */
    @Override
    public Long recalculateBatch(long afterId, int limit) {
        // 定时任务按主键往后扫，一次最多 200 个，禁止加载全表。
        int batch = limit < 1 ? 1 : Math.min(limit, 200);
        List<Long> ids = accounts.listIdsAfter(afterId, batch);
        Long last = null;
        for (Long id : ids) {
            UserAccountDO account = accounts.selectById(id);
            if (account != null && account.getUserId() != null) {
                recalculate(account.getUserId());
            }
            last = id;
        }
        return last;
    }

    /**
     * 只组装本页名单。多取的那一条只用来拼下一页游标，不进 items。
     *
     * @param userId       本人 8 位用户号
     * @param rows            多取一条后的边
     * @param size            本页条数
     * @param snapshot        该类红点
     * @param peerIdOf 从本页关系中提取对方用户号
     * @return 本页和红点
     */
    private RelationListResult paged(String userId, List<UserFollowDO> rows, int size,
                                     RedDotSnapshot snapshot, Function<UserFollowDO, String> peerIdOf) {
        // pageRows 丢掉多取的那一条，只组装本页。下一页游标仍用完整 rows 判断。
        List<UserFollowDO> pageRows = CursorPages.pageRows(rows, size);
        List<RelationMember> members = lists.members(userId, pageRows, peerIdOf);
        return RelationListResult.of(CursorPages.page(rows.size(), size, pageRows, UserFollowDO::getCreated,
                UserFollowDO::getId, members), snapshot);
    }

    /**
     * 写事务回滚后再重试锁冲突，提交阶段的失败由事务管理器返回。
     */
    private void inRelationTransaction(Runnable action) {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        // 每次尝试使用独立的读已提交事务，等待账号锁后才能读取持锁方刚提交的关系。
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        PessimisticLockingFailureException lastFailure = null;
        for (int attempt = 0; attempt < MAX_LOCK_ATTEMPTS; attempt++) {
            lastFailure = transaction.execute(status -> {
                try {
                    action.run();
                    return null;
                } catch (PessimisticLockingFailureException ex) {
                    // 锁没拿到，本事务作废，外层换新事务再试。
                    status.setRollbackOnly();
                    return ex;
                }
            });
            if (lastFailure == null) {
                return;
            }
        }
        throw new BizException(ErrorCode.BUSY, "操作繁忙，请稍后重试", lastFailure);
    }

    /**
     * 查关系用的对方账号。不存在或已注销当用户不存在。
     */
    private UserAccountDO requireVisible(String userId) {
        return requirePresent(accountByUserId(userId));
    }

    /**
     * 两边 8 位号去掉首尾空白后是否同一个。任一侧为空不当自己。
     *
     * @param fromUserId   发起者
     * @param targetUserId 对方
     * @return 相同为 true
     */
    private static boolean sameUserId(String fromUserId, String targetUserId) {
        // 任一侧为空不当自己，交给后面的账号校验返回 404。
        if (fromUserId == null || targetUserId == null) {
            return false;
        }
        return fromUserId.strip().equals(targetUserId.strip());
    }

    /**
     * 按 8 位用户号取账号。空号或空白不查库，直接当不存在。
     *
     * @param userId 8 位用户号
     * @return 账号，没有时为空
     */
    private UserAccountDO accountByUserId(String userId) {
        // 空号不查库，避免把空白当成一个用户号。
        if (userId == null || userId.isBlank()) {
            return null;
        }
        return accounts.getByUserId(userId.strip());
    }

    /**
     * 注销或不存在都当用户不存在，返回 404。
     *
     * @param account 查到的账号
     * @return 仍在使用的账号
     */
    private static UserAccountDO requirePresent(UserAccountDO account) {
        requireAccount(account);
        // 注销账号仍占主键，对外按不存在，不把注销状态单独暴露。
        if (AccountStatus.CANCELLED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return account;
    }

    /**
     * 只检查账号是否存在，允许清理指向已注销账号的关注边。
     */
    private static UserAccountDO requireAccount(UserAccountDO account) {
        // 查不到账号时没有边可写。注销留给调用方决定是否还要清边。
        if (account == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return account;
    }

    /**
     * 按业务身份返回锁内账号，不把锁的物理顺序传到写入逻辑。
     *
     * @author scx
     */
    private record LockedPair(
            /** 当前操作者。 */ UserAccountDO actor,
            /** 请求目标。 */ UserAccountDO target) {
    }

    /** 双向操作都按用户号升序锁定，避免相反方向交叉等待。 */
    private LockedPair lockPair(String actor, String target) {
        if (actor.equals(target)) {
            throw new BizException(ErrorCode.CANNOT_FOLLOW_SELF);
        }
        if (actor.compareTo(target) < 0) {
            return new LockedPair(accounts.lockRelationAccount(actor), accounts.lockRelationAccount(target));
        }
        var lockedTarget = accounts.lockRelationAccount(target);
        return new LockedPair(accounts.lockRelationAccount(actor), lockedTarget);
    }

    /** 发起人可以知道本人封禁或资料不全的具体原因。 */
    private static UserAccountDO requireFollower(UserAccountDO account) {
        requirePresent(account);
        if (AccountStatus.BANNED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.BANNED);
        }
        // 游客也有 NORMAL 状态，发起关注需另行确认账号类型。
        if (!AccountType.REGULAR.matches(account.getAccountType())) {
            throw new BizException(ErrorCode.GUEST_RESTRICTED);
        }
        if (!AccountStatus.NORMAL.matches(account.getStatus())) {
            throw new BizException(ErrorCode.PROFILE_INCOMPLETE);
        }
        return account;
    }

    /** 不向操作人披露其他账号不可关注的具体原因。 */
    private static UserAccountDO requireFollowTarget(UserAccountDO account) {
        requirePresent(account);
        // 双向关注会自动建立好友关系，目标也必须是正常正式账号。
        if (!AccountType.REGULAR.matches(account.getAccountType()) || !AccountStatus.NORMAL.matches(account.getStatus())) {
            throw new BizException(ErrorCode.TARGET_USER_UNAVAILABLE);
        }
        return account;
    }
}
