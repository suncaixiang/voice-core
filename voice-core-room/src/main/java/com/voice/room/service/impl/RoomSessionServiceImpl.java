package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.model.RoomSessionView;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.service.RoomSessionService;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.enums.AccountType;
import com.voice.user.manager.LoginSessions;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/**
 * 申请、确认、续签和退出房间会话。
 *
 * @author scx
 */
@Service
public class RoomSessionServiceImpl implements RoomSessionService {
    /** 业务准入和敏感写入前的身份复核。 */
    @Resource
    private RoomAccessPolicy access;
    /** 管理员写入与缓存回填复用同一房间锁。 */
    @Resource
    private RoomMemberSnapshot snapshot;
    /** 按房间号读取当前密码摘要。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 登录对应的房间会话。 */
    @Resource
    private RoomSessionStore sessionStore;
    /** 房间密码摘要计算与校验。 */
    @Resource
    private RoomPasswords passwords;
    /** 声网听众凭证。 */
    @Resource
    private RoomRtc rtc;
    /** 游客进房写入与转正互斥，只在写入 Redis 的短事务内锁账号。 */
    @Resource
    private PlatformTransactionManager userTransactionManager;
    /** 账号类型及状态以拿到行锁后的结果为准。 */
    @Resource
    private UserAccountMapper accounts;
    /** 防止等待期间失效的游客会话写入房间。 */
    @Resource
    private LoginSessions loginSessions;

    /** 房间准入缓存。 */
    @Resource
    private RoomBlacklistStore admission;

    @Override
    public void warmAdmission(String roomNo) {
        admission.ensureLoaded(roomNo);
    }

    @Override
    public boolean heartbeat(String roomNo, String userId, String loginSessionId) {
        return sessionStore.heartbeat(roomNo, userId, loginSessionId);
    }

    @Override
    public RoomSessionView join(RoomSessionCommand command, String requestId, String password) {
        // 带房间会话的请求只能续签，不能利用过期凭证重新进房或切房。
        if (command.sessionId() != null) {
            RoomSessionView active = requireSession(command);
            rtc.requireConfigured();
            return rtc.issue(active);
        }
        // 先拦准入和声网配置，再写 Redis，避免半成品会话。
        access.requireAdmission(command);
        rtc.requireConfigured();
        // 公开房和未携带密码的请求沿用快照路径，不读取密码摘要。
        String proof = password == null || password.isEmpty() ? ""
                : passwords.verify(rooms.getByRoomNo(command.roomNo()), password);
        // 缓存回填、密码校验和 RTC 签发均在游客账号锁外执行。
        RoomSessionView session = snapshot.admit(command.roomNo(), command.userId(), () -> apply(command, requestId, proof));
        return rtc.issue(session);
    }

    /** 先入房则转正时清理，先转正则拒绝迟到的游客申请。续签不经过这里。 */
    private RoomSessionView apply(RoomSessionCommand command, String requestId, String proof) {
        if (!AccountType.GUEST.matches(command.accountType())) {
            return createSession(command, requestId, proof);
        }
        return new TransactionTemplate(userTransactionManager).execute(tx -> {
            var current = accounts.lockRelationAccount(command.userId());
            if (current == null || !AccountType.GUEST.matches(current.getAccountType())
                    || !command.status().equals(current.getStatus())) {
                throw new BizException(ErrorCode.ROOM_PERMISSION_DENIED);
            }
            if (!loginSessions.matchesCurrent(command.userId(), command.loginSessionId())) {
                throw new BizException(ErrorCode.SESSION_REVOKED);
            }
            return createSession(command, requestId, proof);
        });
    }

    /** 首次申请生成独立的临时编号，网络重试由进房脚本按请求号去重。 */
    private RoomSessionView createSession(RoomSessionCommand command, String requestId, String proof) {
        return sessionStore.join(command.roomNo(), command, UUID.randomUUID().toString(), rtc.uid(), requestId, proof);
    }

    @Override
    public RoomSessionView confirm(RoomSessionCommand command) {
        // 确认仍要房间开放且账号可旁听，旧会话失效由脚本返回 invalid。
        access.requireAdmission(command);
        return snapshot.admit(command.roomNo(), command.userId(), () -> sessionStore.confirm(command.roomNo(), command, command.sessionId()));
    }

    @Override
    public void leave(RoomSessionCommand command) {
        // 迟到的 leave 对不上当前 sid 时脚本直接忽略。
        sessionStore.leave(command);
    }

    @Override
    public void leaveByLoginSession(String userId, String loginSessionId) {
        sessionStore.leaveByLoginSession(userId, loginSessionId);
    }

    @Override
    public RoomSessionView current(RoomSessionCommand command) {
        String roomNo = sessionStore.currentRoomNo(command.userId(), command.loginSessionId());
        // 没有已确认房间时不查资料，直接空。
        if (roomNo == null) {
            return null;
        }
        access.requireAccess(roomNo, command);
        return snapshot.readSession(roomNo, command.userId(), () -> sessionStore.current(roomNo, command));
    }

    @Override
    public RoomSessionView requireSession(RoomSessionCommand command) {
        String roomNo = sessionStore.currentRoomNo(command.userId(), command.loginSessionId());
        access.requireCurrent(roomNo, command);
        // 读取索引后用户可能已切房，在同一批次再核对会话、成员记录、黑名单和心跳。
        return snapshot.readSession(roomNo, command.userId(), () -> sessionStore.verify(roomNo, command));
    }
}
