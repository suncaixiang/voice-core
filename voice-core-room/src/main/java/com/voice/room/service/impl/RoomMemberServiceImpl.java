package com.voice.room.service.impl;

import com.voice.common.text.AppClock;
import com.voice.common.transaction.AfterCommit;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.common.api.CursorPages;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.CursorCodec;
import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomAccessType;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomMemberListView;
import com.voice.room.model.RoomMemberPageView;
import com.voice.room.model.RoomMemberView;
import com.voice.room.model.RoomSessionView;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.service.RoomMemberService;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 房间会话与管理员关系。进退房只改 Redis 在线状态，管理员关系随房间解散清理。
 *
 * @author scx
 */
@Service
public class RoomMemberServiceImpl implements RoomMemberService {
    /** 业务准入和敏感写入前的身份复核。 */
    @Resource
    private RoomAccessPolicy access;
    /** 管理员写入与缓存回填复用同一房间锁。 */
    @Resource
    private RoomMemberSnapshot snapshot;
    /** 按房间号领取和完成关闭补偿任务。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 以纪元为起点，在游标时间位保存名单版本。 */
    private static final LocalDateTime OFFSET_EPOCH =
            LocalDateTime.ofInstant(Instant.EPOCH, ZoneOffset.ofHours(3));

    /** 维护房间管理员关系。 */
    @Resource
    private RoomAdminMapper relations;
    /** 按名单批量查询展示资料。 */
    @Resource
    private UserAccountMapper accounts;
    /** 管理员写入与缓存回填共用房间行锁。 */
    @Resource
    private TransactionTemplate transactions;
    /** 在线状态和管理员缓存。 */
    @Resource
    private RoomMemberStore store;
    /** 密码摘要及版本校验。 */
    @Resource
    private RoomPasswords passwords;
    /** 声网听众凭证。 */
    @Resource
    private RoomRtc rtc;

    @Override
    public RoomSessionView join(RoomSessionCommand command, String requestId, String password) {
        // 带房间会话的请求只能续签，不能利用过期凭证重新进房或切房。
        if (command.sessionId() != null) {
            RoomSessionView active = requireSession(command);
            rtc.requireConfigured();
            return rtc.issue(active);
        }
        // 先拦准入和声网配置，再写 Redis，避免半成品会话。
        access.requireAccess(command.roomNo(), command);
        rtc.requireConfigured();
        // 公开房和未携带密码的请求沿用快照路径，不读取密码摘要。
        String proof = password == null || password.isEmpty() ? ""
                : passwords.verify(rooms.getByRoomNo(command.roomNo()), password);
        RoomSessionView session = snapshot.read(command.roomNo(), () ->
                store.join(command.roomNo(), command, UUID.randomUUID().toString(), rtc.uid(), requestId, proof));
        return rtc.issue(session);
    }

    /** 设置和修改共用相同的权限与版本约束。 */
    @Override
    public void setPassword(RoomSessionCommand operator, String password) {
        changePassword(operator, RoomAccessType.PASSWORD, password);
    }

    /** 取消后重新开放，历史锁定不影响新版本。 */
    @Override
    public void removePassword(RoomSessionCommand operator) {
        changePassword(operator, RoomAccessType.OPEN, null);
    }

    /** 与管理员变更共用行锁，先使旧快照不可用，提交后由下一次访问回填。 */
    private void changePassword(RoomSessionCommand operator, RoomAccessType type, String password) {
        String roomNo = operator.roomNo();
        transactions.executeWithoutResult(tx -> {
            RoomInfoDO row = access.lockManagedRoom(operator);
            if (type == RoomAccessType.OPEN && type.matches(row.getAccessType())) {
                return;
            }
            String hash = type == RoomAccessType.OPEN ? null
                    : passwords.hash(roomNo, row.getPasswordVersion() + 1, password);
            if (rooms.changePassword(roomNo, type.name(), hash, AppClock.now()) != 1) {
                throw new BizException(ErrorCode.NOT_FOUND);
            }
            // 让等待回填的请求在事务结束后读取最新版本。
            store.invalidate(roomNo);
        });
    }

    @Override
    public RoomSessionView confirm(RoomSessionCommand command) {
        // 确认仍要房间开放且账号可旁听，旧会话失效由脚本返回 invalid。
        access.requireAccess(command.roomNo(), command);
        return snapshot.read(command.roomNo(), () -> store.confirm(command.roomNo(), command, command.sessionId()));
    }

    @Override
    public void leave(RoomSessionCommand command) {
        // 迟到的 leave 对不上当前 sid 时脚本直接忽略。
        store.leave(command);
    }

    @Override
    public RoomSessionView current(RoomSessionCommand command) {
        String roomNo = store.currentRoomNo(command.userId(), command.loginSessionId());
        // 没有已确认房间时不查资料，直接空。
        if (roomNo == null) {
            return null;
        }
        access.requireAccess(roomNo, command);
        return snapshot.read(roomNo, () -> store.current(roomNo, command));
    }

    @Override
    public RoomSessionView requireSession(RoomSessionCommand command) {
        String roomNo = store.currentRoomNo(command.userId(), command.loginSessionId());
        access.requireCurrent(roomNo, command);
        // 读取索引后用户可能已切房，交给 Lua 再核对会话、成员记录和心跳。
        return snapshot.read(roomNo, () -> store.verify(roomNo, command));
    }

    @Override
    public RoomMemberPageView list(String roomNo, String cursor, Integer size) {
        int pageSize = CursorPages.size(size);
        // 多取一条判断有没有下一页。偏移来自游标主键。
        CursorCodec.Cursor decoded = CursorPages.decode(cursor);
        long offset = offsetOf(decoded);
        RoomMemberListView raw = snapshot.read(roomNo, () -> store.members(roomNo, offset, CursorPages.fetchSize(pageSize)));
        // 进退房或角色变化会改变排序，旧偏移不能用于新快照。
        if (decoded != null && decoded.millis() != raw.version()) {
            throw new BizException(ErrorCode.ROOM_LIST_CHANGED);
        }
        List<RoomMemberView> fetched = profiles(raw).list();
        List<RoomMemberView> items = CursorPages.pageRows(fetched, pageSize);
        return new RoomMemberPageView(raw.version(), items, nextOffsetCursor(raw.version(), offset, pageSize, fetched.size()));
    }

    @Override
    public RoomMemberPageView admins(String roomNo) {
        // 配置调低后仍要看到全部已有管理员，便于房主移除。
        RoomMemberListView raw = profiles(snapshot.read(roomNo, () -> store.admins(roomNo)));
        return new RoomMemberPageView(raw.version(), raw.list(), null);
    }

    /**
     * 时间位保存版本，编号位保存偏移。
     */
    private static long offsetOf(CursorCodec.Cursor decoded) {
        if (decoded == null) {
            return 0L;
        }
        // 限制偏移范围，避免超大偏移超出有序集合排名范围。
        if (decoded.millis() < 0L || decoded.id() < 0L || decoded.id() > Integer.MAX_VALUE) {
            throw new BizException(ErrorCode.BAD_REQUEST, "分页游标不正确");
        }
        return decoded.id();
    }

    /**
     * 还有下一页时，下一游标的主键是本页结束后的偏移。
     */
    private static String nextOffsetCursor(long version, long offset, int pageSize, int fetched) {
        if (fetched <= pageSize) {
            return null;
        }
        return CursorCodec.encode(OFFSET_EPOCH.plus(version, java.time.temporal.ChronoUnit.MILLIS), offset + pageSize);
    }

    /**
     * 仅批量查本页账号，保留脚本返回的顺序和同一时刻的版本。
     */
    private RoomMemberListView profiles(RoomMemberListView page) {
        List<String> ids = page.list().stream().map(RoomMemberView::userId).toList();
        if (ids.isEmpty()) {
            return page;
        }
        Map<String, UserAccountDO> users = accounts.listByUserIds(ids).stream()
                .collect(Collectors.toMap(UserAccountDO::getUserId, Function.identity(), (left, right) -> left));
        // 批量查询不保证返回顺序，按 Redis 快照匹配资料，保留身份和进房顺序。
        List<RoomMemberView> rows = page.list().stream().map(row -> profile(row, users.get(row.userId()))).toList();
        return new RoomMemberListView(page.total(), page.version(), rows);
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

    @Override
    public void addAdmin(RoomSessionCommand operator, String targetUserId) {
        change(operator, targetUserId, true);
    }

    @Override
    public void removeAdmin(RoomSessionCommand operator, String targetUserId) {
        change(operator, targetUserId, false);
    }

    /**
     * 先失效缓存再提交。回填失败时读请求必须重新取锁，不能沿用旧权限。
     */
    private void change(RoomSessionCommand operator, String targetUserId, boolean add) {
        String roomNo = operator.roomNo();
        String ownerUserId = operator.userId();
        // 同一房间的管理员增删共用房间行锁，避免并发申请同时占用最后一个名额。
        Boolean changed = transactions.execute(tx -> {
            RoomInfoDO row = snapshot.lock(roomNo);
            access.requireAdminChange(row, ownerUserId, targetUserId);
            List<String> ids = relations.admins(roomNo);
            // 幂等：已是管理员再加、不是管理员再删，都不写库。
            if (ids.contains(targetUserId) == add) {
                access.verifyOwner(operator);
                return false;
            }
            if (add) {
                access.checkTarget(roomNo, targetUserId, ids.size());
                relations.add(roomNo, targetUserId, ownerUserId);
            } else {
                relations.remove(roomNo, targetUserId);
            }
            // 等待行锁或写库期间可能切房。提交前重新核验，旧会话抛错回滚。
            access.verifyOwner(operator);
            // 目标可能在事务执行期间离开，取消权限时允许离线。
            if (add && !store.online(roomNo, targetUserId)) {
                throw new BizException(ErrorCode.TARGET_USER_UNAVAILABLE);
            }
            // 缓存先删掉，事务外再回填，避免并发读到半新半旧。
            store.invalidate(roomNo);
            return true;
        });
        snapshot.load(roomNo);
        // 只广播实际发生的身份变化，重复请求不增加房间版本号。
        if (Boolean.TRUE.equals(changed)) {
            store.notifyRole(roomNo, targetUserId, add ? RoomRole.ADMIN : RoomRole.MEMBER);
        }
    }

    @Override
    public void close(String roomNo) {
        // 库里的管理员边先清，再关 Redis，避免旧会话确认成功。
        relations.clear(roomNo);
        // 解散状态与清理任务同事务提交，回滚时保留原房间在线状态。
        AfterCommit.run(() -> finishClose(roomNo));
    }

    /** 即时处理与定时补偿共用领取逻辑，失败后释放给下一轮重试。 */
    private void finishClose(String roomNo) {
        try {
            if (rooms.claimClose(roomNo, AppClock.now()) == 1) {
                store.close(roomNo);
                rooms.finishClose(roomNo);
            }
        } catch (RuntimeException ex) {
            org.slf4j.LoggerFactory.getLogger(RoomMemberServiceImpl.class).warn("房间关闭等待重试 roomNo={}", roomNo, ex);
        }
    }

    @Override
    public void cleanup() {
        store.cleanup();
        rooms.pendingClosures(AppClock.now()).forEach(this::finishClose);
    }

    @Override
    public void revokeExpired() {
        rtc.revokeExpired();
    }
}
