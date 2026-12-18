package com.voice.user.service.impl;

import com.voice.user.model.RelationLimits;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.api.CursorPages;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.common.text.CursorCodec;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.RedDotType;
import com.voice.user.model.RedDotSnapshot;
import com.voice.user.service.BizOutboxPublisher;
import com.voice.user.service.RedDotService;
import com.voice.user.dao.UserFollowMapper;
import com.voice.user.dao.UserFollowRecordMapper;
import com.voice.user.dataobject.UserFollowDO;
import com.voice.user.dataobject.UserFollowRecordDO;
import com.voice.user.enums.FollowRecordType;
import com.voice.user.enums.UserRelationStatus;
import com.voice.user.model.RelationListQuery;
import com.voice.user.model.RelationListResult;
import com.voice.user.model.RelationMember;
import com.voice.user.model.UserStatisticsView;
import com.voice.user.service.UserRelationLimitService;
import com.voice.user.service.UserRelationService;
import jakarta.annotation.Resource;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 关注、取关、移除粉丝、名单和统计校准。关注和取关在同一事务写边、流水和数量，关注再写红点和出站帧。
 *
 * @author scx
 */
@Service
public class UserRelationServiceImpl implements UserRelationService {
    /** 包含首次执行在内，数据库锁冲突最多尝试三次。 */
    private static final int MAX_LOCK_ATTEMPTS = 3;

    /** 关注边。 */
    @Resource
    private UserFollowMapper follows;
    /** 关注、取关流水。 */
    @Resource
    private UserFollowRecordMapper records;
    /** 关注数、粉丝数、好友数。 */
    @Resource
    private RelationStatsSupport stats;
    /** 账号。 */
    @Resource
    private UserAccountMapper accounts;
    /** 关注和好友上限。 */
    @Resource
    private UserRelationLimitService limits;
    /** 三类红点。关注时写入，名单接口读取。 */
    @Resource
    private RedDotService redDots;
    /** 出站帧。和新关注同一事务写入。 */
    @Resource
    private BizOutboxPublisher outbox;
    /** 出站帧 JSON。 */
    @Resource
    private ObjectMapper json;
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
        inRelationTransaction(() -> changeRelation(fromUserId, targetUserId, FollowRecordType.FOLLOW, true));
    }

    @Override
    public void unfollow(String fromUserId, String targetUserId) {
        // 发起者是关注人。没有边也成功，不在这里先查。
        inRelationTransaction(() -> changeRelation(fromUserId, targetUserId, FollowRecordType.UNFOLLOW, true));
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
        inRelationTransaction(() -> changeRelation(targetUserId, fromUserId, FollowRecordType.UNFOLLOW, false));
    }

    /**
     * 校验账号并按主键顺序锁定双方。锁定后重新检查账号状态。
     *
     * @param fromUserId      关注人 8 位用户号
     * @param targetUserId    被关注人 8 位用户号
     * @param recordType      关注或取关
     * @param actorIsFollower true 时发起者是关注人，移除粉丝时为 false
     */
    private void changeRelation(String fromUserId, String targetUserId, FollowRecordType recordType,
                                boolean actorIsFollower) {
        // 取关时发起者必须仍在；对方可以已注销。移除粉丝时发起者是被关注人。
        String fromId = requireChangeAccount(accountByUserId(fromUserId), recordType, actorIsFollower).getUserId();
        String toId = requireChangeAccount(accountByUserId(targetUserId), recordType, !actorIsFollower).getUserId();
        if (fromId.equals(toId)) {
            if (recordType == FollowRecordType.FOLLOW) {
                throw new BizException(ErrorCode.CANNOT_FOLLOW_SELF);
            }
            // 取关自己没有边，直接成功。
            return;
        }

        // 所有关系写操作按同一顺序锁账号。加锁后重新检查状态，再读取关系和统计。
        boolean fromFirst = fromId.compareTo(toId) < 0;
        UserAccountDO first = accounts.lockRelationAccount(fromFirst ? fromId : toId);
        UserAccountDO second = accounts.lockRelationAccount(fromFirst ? toId : fromId);
        UserAccountDO from = fromFirst ? first : second;
        UserAccountDO target = fromFirst ? second : first;
        // 持锁后再验一次，防止等待锁期间账号状态变了。
        requireChangeAccount(from, recordType, actorIsFollower);
        requireChangeAccount(target, recordType, !actorIsFollower);
        applyChange(from, target, recordType);
    }

    /**
     * 锁内判定关系是否变化，并同步写入本次变化的计数、流水和通知。
     */
    private void applyChange(UserAccountDO from, UserAccountDO target, FollowRecordType recordType) {
        String fromId = from.getUserId();
        String toId = target.getUserId();
        boolean following = recordType == FollowRecordType.FOLLOW;
        boolean hasEdge = follows.countPair(fromId, toId) > 0;
        // 已关注再关注、没边再取关，都不改数量、不写流水。
        if (hasEdge == following) {
            return;
        }
        // 对方也关注自己才动好友数。
        boolean reverseEdge = follows.countPair(toId, fromId) > 0;
        int sign = recordType.delta();
        int friendDelta = reverseEdge ? sign : 0;
        // 关注人改关注数，被关注人改粉丝数。
        UserStatisticsView fromCounts = stats.countsForChange(fromId, sign, 0L, friendDelta);
        // 取关无需加载上限，互关双方共享同一份配置。
        RelationLimits snapshot = following ? limits.current() : null;
        if (following) {
            snapshot.assertFollowing(fromCounts.getFollowingCount());
        }
        UserStatisticsView toCounts = stats.countsForChange(toId, 0, sign, friendDelta);
        // 这次会变成好友时，双方好友上限都要过。取关、移除粉丝不卡上限。
        if (following && reverseEdge) {
            snapshot.assertFriend(fromCounts.getFriendCount());
            snapshot.assertTargetFriend(toCounts.getFriendCount());
        }

        LocalDateTime now = AppClock.now();
        writeEdge(fromId, toId, following, now);
        insertRecord(fromId, toId, recordType, now);
        stats.saveCounts(fromId, fromCounts, sign, 0L, friendDelta, now);
        stats.saveCounts(toId, toCounts, 0, sign, friendDelta, now);
        // 只有新关注写红点和出站帧。取关、移除粉丝不通知对方。
        if (following) {
            FollowFrames.notifyFollow(redDots, outbox, json, from, target, reverseEdge);
        }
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
     * @param query 本人 8 位用户号、游标和条数
     * @return 本页和关注红点
     */
    @Override
    public RelationListResult listFollowing(RelationListQuery query) {
        return list(query, RedDotType.FOLLOWING, true);
    }

    /**
     * 本人粉丝名单。按关注时间倒序，带粉丝红点。排除已注销。
     *
     * @param query 本人 8 位用户号、游标和条数
     * @return 本页和粉丝红点
     */
    @Override
    public RelationListResult listFollower(RelationListQuery query) {
        return list(query, RedDotType.FOLLOWER, false);
    }

    /**
     * 互相关注的好友名单。按较晚的关注时间倒序，带好友红点。排除已注销。
     *
     * @param query 本人 8 位用户号、游标和条数
     * @return 本页和好友红点
     */
    @Override
    public RelationListResult listFriend(RelationListQuery query) {
        RedDotSnapshot snapshot = redDots.get(query.getUserId(), RedDotType.FRIEND);
        CursorCodec.Cursor cursor = CursorPages.decode(query.getCursor());
        int size = CursorPages.size(query.getSize());
        // 多取一条只用来判断有没有下一页，不进本页名单。
        List<UserFollowDO> rows = follows.listFriend(query.getUserId(), CursorPages.time(cursor),
                CursorPages.id(cursor), CursorPages.fetchSize(size));
        return paged(query.getUserId(), rows, size, snapshot, true);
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
     * 持有账号锁后，按同一份关系边校准三列。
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
     * 按关注或粉丝边分页，并带上该类红点。多取一条只用来判断有没有下一页。
     *
     * @param query     本人 8 位用户号、游标和条数
     * @param type      关注或粉丝红点
     * @param following true 查我关注的人，false 查关注我的人
     * @return 本页和红点
     */
    private RelationListResult list(RelationListQuery query, RedDotType type, boolean following) {
        RedDotSnapshot snapshot = redDots.get(query.getUserId(), type);
        CursorCodec.Cursor cursor = CursorPages.decode(query.getCursor());
        int size = CursorPages.size(query.getSize());
        // following 为 true 查我关注的人，false 查关注我的人。多取一条拼下一页游标。
        List<UserFollowDO> rows = following
                ? follows.listFollowing(query.getUserId(), CursorPages.time(cursor), CursorPages.id(cursor),
                        CursorPages.fetchSize(size))
                : follows.listFollower(query.getUserId(), CursorPages.time(cursor), CursorPages.id(cursor),
                        CursorPages.fetchSize(size));
        return paged(query.getUserId(), rows, size, snapshot, following);
    }

    /**
     * 只组装本页名单。多取的那一条只用来拼下一页游标，不进 items。
     *
     * @param userId       本人 8 位用户号
     * @param rows            多取一条后的边
     * @param size            本页条数
     * @param snapshot        该类红点
     * @param peerIsFollowing true 时对方是我关注的人
     * @return 本页和红点
     */
    private RelationListResult paged(String userId, List<UserFollowDO> rows, int size,
                                     RedDotSnapshot snapshot, boolean peerIsFollowing) {
        // pageRows 丢掉多取的那一条，只组装本页。下一页游标仍用完整 rows 判断。
        List<UserFollowDO> pageRows = CursorPages.pageRows(rows, size);
        List<RelationMember> members = lists.members(userId, pageRows, peerIsFollowing);
        return RelationListResult.of(CursorPages.page(rows.size(), size, pageRows, UserFollowDO::getCreated,
                UserFollowDO::getId, members), snapshot);
    }

    /**
     * 持有双方账号锁时，实际写入或删除一条方向边。
     */
    private void writeEdge(String fromId, String toId, boolean following, LocalDateTime now) {
        // 锁内已判定边会变化，写入必须正好一行。
        int changed = following ? follows.insertEdge(fromId, toId, now) : follows.deleteByPair(fromId, toId);
        if (changed != 1) {
            throw new IllegalStateException("Expected one follow edge to change");
        }
    }

    /**
     * 写入关注或取关流水。只记动作。和边、数量同一事务。
     *
     * @param followerId  关注人主键
     * @param followingId 被关注人主键
     * @param recordType  关注或取关
     * @param created     本次变更时间
     */
    private void insertRecord(String followerId, String followingId, FollowRecordType recordType, LocalDateTime created) {
        UserFollowRecordDO row = new UserFollowRecordDO();
        row.setFollowerId(followerId);
        row.setFollowingId(followingId);
        row.setRecordType(recordType.name());
        row.setCreated(created);
        records.insertRecord(row);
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
     * 按动作和参与方校验账号状态。
     */
    private static UserAccountDO requireChangeAccount(UserAccountDO account, FollowRecordType recordType,
                                                      boolean self) {
        if (recordType == FollowRecordType.FOLLOW) {
            return requireNormalForFollow(account, self);
        }
        // 取关、移除粉丝：发起者未注销即可；对方允许已注销，用来清边。
        return self ? requirePresent(account) : requireAccount(account);
    }

    /**
     * 关注双方都必须是正常账号。注销当不存在。
     * 自己封禁 40301、资料未完成 40310；对方封禁或资料未完成 40306。
     *
     * @param account 查到的账号
     * @param self    是否发起者
     * @return 正常账号
     */
    private static UserAccountDO requireNormalForFollow(UserAccountDO account, boolean self) {
        requirePresent(account);
        // 正常账号直接过。注销已在上面按不存在拒绝。
        if (AccountStatus.NORMAL.matches(account.getStatus())) {
            return account;
        }
        // 对方封禁或资料未完成都按不可关注，不把对方状态暴露给发起者。
        if (!self) {
            throw new BizException(ErrorCode.TARGET_USER_UNAVAILABLE);
        }
        // 发起者封禁和资料未完成要分开，客户端提示不同。
        if (AccountStatus.BANNED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.BANNED);
        }
        // 剩下的发起者状态只有资料未完成。
        throw new BizException(ErrorCode.PROFILE_INCOMPLETE);
    }
}
