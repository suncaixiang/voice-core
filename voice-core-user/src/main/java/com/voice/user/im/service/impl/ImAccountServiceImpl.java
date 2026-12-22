package com.voice.user.im.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.transaction.AfterCommit;
import com.voice.infrastructure.agora.AgoraChatClient;
import com.voice.infrastructure.agora.AgoraChatProperties;
import com.voice.infrastructure.agora.AgoraChatTokens;
import com.voice.infrastructure.redis.RedisBatch;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.im.ImUserIds;
import com.voice.user.im.dao.UserImAccountMapper;
import com.voice.user.im.dataobject.UserImAccountDO;
import com.voice.user.im.enums.ImRegisterStatus;
import com.voice.user.im.model.ImCredential;
import com.voice.user.im.model.ImProfileView;
import com.voice.user.im.service.ImAccountService;
import com.voice.user.manager.CommittedTasks;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * IM 账号写入本地后异步注册声网。凭证接口会兜底。不在事务里调 REST。
 *
 * @author scx
 */
@Service
public class ImAccountServiceImpl implements ImAccountService {
    /** 本地登记和远端注册。 */
    @Resource
    private ImRegistration registration;
    /** 提交回调不得占用原连接等待新事务。 */
    @Resource
    private CommittedTasks tasks;
    /** 同环境实例共享进度，不同环境独立扫描。 */
    @org.springframework.beans.factory.annotation.Value("${voice.jobs.prefix:voice}")
    private String jobPrefix;
    /** 注册失败只打 username。 */
    private static final Logger LOG = LoggerFactory.getLogger(ImAccountServiceImpl.class);
    /** 定时任务每批条数。 */
    private static final int FLUSH_LIMIT = 100;
    /** 聊天资料一次最多查多少个展示号。 */
    private static final int PROFILE_LIMIT = 50;

    /** 多实例接续未注册账号扫描进度。 */
    @Resource
    private org.redisson.api.RedissonClient redis;
    /** 本地 IM 账号。 */
    @Resource
    private UserImAccountMapper accounts;
    /** 业务账号。 */
    @Resource
    private UserAccountMapper users;
    /** 声网 REST 与 Token。 */
    @Resource
    private AgoraChatClient chat;
    /** Token 有效期。 */
    @Resource
    private AgoraChatProperties properties;
    /** 私聊校验和远端注册。 */
    @Resource
    private ImChatSupport chatSupport;

    @Override
    public void enqueue(String userId) {
        registration.insertPending(userId);
        // 待注册记录已随业务提交，远端异常由定时任务再次处理。
        AfterCommit.run(() -> tasks.register(() -> registration.registerRemote(userId)));
    }

    @Override
    public int flushPending() {
        var sent = new java.util.concurrent.atomic.AtomicInteger();
        RedisBatch.scan(redis, jobPrefix + ":im:register", cursor -> registerBatch(cursor, sent));
        return sent.get();
    }

    /** 扫到末尾再回头处理本批未成功的记录。 */
    private Long registerBatch(long cursor, java.util.concurrent.atomic.AtomicInteger sent) {
        int limit = Math.min(FLUSH_LIMIT, tasks.registrationCapacity());
        if (limit == 0) {
            return cursor;
        }
        List<UserImAccountDO> rows = accounts.listUnregisteredAfter(cursor, limit);
        long accepted = cursor;
        for (UserImAccountDO row : rows) {
            String userId = row.getUserId();
            if (userId != null) {
                // 游标锁内只投递，账号锁与远程注册都在工作线程执行。
                if (!tasks.register(() -> registration.retryRegistration(userId))) {
                    return accepted;
                }
                sent.incrementAndGet();
            }
            accepted = row.getId();
        }
        return rows.size() < limit ? null : accepted;
    }

    @Override
    public ImCredential credential(UserAccountDO account) {
        requireImAccount(account);
        UserImAccountDO row = ensureRegistered(account.getUserId());
        Duration ttl = properties.getUserTokenTtl();
        String token = chat.userToken(row.getImUserId(), ttl);
        long expireAt = Instant.now().plusSeconds(AgoraChatTokens.seconds(ttl)).toEpochMilli();
        return new ImCredential(chat.appId(), row.getImUserId(), token, expireAt);
    }

    @Override
    public List<ImProfileView> profiles(List<String> publicUserIds) {
        List<String> ids = cleanIds(publicUserIds);
        // 清洗后一个号都没有，不必查库。
        if (ids.isEmpty()) {
            return List.of();
        }
        List<UserAccountDO> rows = users.listByUserIds(ids);
        List<ImProfileView> views = new ArrayList<>();
        for (UserAccountDO row : rows) {
            // 注销账号不再出现在聊天资料里，避免客户端还能点进去。
            if (row == null || row.getId() == null || AccountStatus.CANCELLED.matches(row.getStatus())) {
                continue;
            }
            views.add(new ImProfileView(row.getUserId(), ImUserIds.of(row.getUserId()),
                    row.getNickname(), row.getAvatarKey()));
        }
        return views;
    }

    @Override
    public void chatPermission(UserAccountDO account, String targetUserId) {
        requireImAccount(account);
        // 封禁已在上面拒绝。剩下未完成资料的账号不能发起私聊。
        if (!AccountStatus.NORMAL.matches(account.getStatus())) {
            throw new BizException(ErrorCode.PROFILE_INCOMPLETE);
        }
        UserAccountDO target = chatSupport.requireChatTarget(account, targetUserId);
        // 双方资格全部通过后才允许给任一方补注册。
        ensureRegistered(account.getUserId());
        ensureRegistered(target.getUserId());
    }

    /** 只为已经通过资格检查的账号补注册，返回签发凭证所需的本地记录。 */
    private UserImAccountDO ensureRegistered(String userId) {
        if (!chat.ready()) {
            throw new BizException(ErrorCode.IM_UNAVAILABLE);
        }
        UserImAccountDO row = accounts.getByUserId(userId);
        // 正常续签无需抢注册锁。缺行或待注册时，锁内复核后再调用声网。
        if (row == null || ImRegistration.pending(row)) {
            row = registration.registerRemote(userId);
        }
        if (row == null || !ImRegisterStatus.REGISTERED.matches(row.getRegisterStatus())) {
            throw new BizException(ErrorCode.IM_UNAVAILABLE);
        }
        return row;
    }

    @Override
    public void disconnectQuietly(String userId) {
        String username = username(userId);
        // 本地还没有声网用户，或声网没配好，强退没有对象。
        if (username == null || !chat.ready()) {
            return;
        }
        try {
            chat.disconnect(username);
        } catch (RuntimeException ex) {
            // 强退失败不能挡住登出或顶号，连接会随会话失效。
            LOG.warn("声网 Chat 强制退出失败 username={}", username);
        }
    }

    @Override
    public void removeQuietly(String userId) {
        UserImAccountDO row = accounts.getByUserId(userId);
        String username = row == null ? ImUserIds.of(userId) : row.getImUserId();
        if (chat.ready()) {
            try {
                chat.disconnect(username);
            } catch (RuntimeException ex) {
                // 强退失败仍继续删远端用户，避免注销停在半路。
                LOG.warn("声网 Chat 注销前强退失败 username={}", username);
            }
            try {
                chat.delete(username);
            } catch (RuntimeException ex) {
                // 远端删不掉也要清本地行，否则这个号无法再注册。
                LOG.warn("声网 Chat 删除用户失败 username={}", username);
            }
        }
        // 没有本地行就不必删库。有行则注销后本地也不再保留。
        if (row != null && row.getId() != null) {
            accounts.deleteById(row.getId());
        }
    }

    @Override
    public void deactivateQuietly(String userId) {
        String username = username(userId);
        // 还没注册到声网，或声网没配好，封禁没有可调用的用户。
        if (username == null || !chat.ready()) {
            return;
        }
        try {
            chat.deactivate(username);
        } catch (RuntimeException ex) {
            // 远端封禁失败不能回滚本地封禁，下次再补。
            LOG.warn("声网 Chat 封禁失败 username={}", username);
        }
    }

    /**
     * 凭证和私聊只允许有效正式账号，发起私聊另需资料完善。
     */
    private static void requireImAccount(UserAccountDO account) {
        // 注销和不存在都按未登录，不把注销状态单独暴露。
        if (account == null || account.getId() == null || AccountStatus.CANCELLED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        // 封禁要单独的错误码，客户端才能提示账号被封。
        if (AccountStatus.BANNED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.BANNED);
        }
        if (!AccountType.REGULAR.matches(account.getAccountType())) {
            throw new BizException(ErrorCode.GUEST_RESTRICTED);
        }
    }

    /**
     * 本地已有的声网 username。没有行时不强造，避免对未注册用户调 REST。
     */
    private String username(String userId) {
        UserImAccountDO row = accounts.getByUserId(userId);
        // 没有落库的 username 不强造，避免对从未注册的用户打 REST。
        if (row != null && row.getImUserId() != null && !row.getImUserId().isBlank()) {
            return row.getImUserId();
        }
        return null;
    }

    /**
     * 去空白、去重，最多 50 个。
     */
    private static List<String> cleanIds(List<String> publicUserIds) {
        // 空列表不查库。
        if (publicUserIds == null || publicUserIds.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (String raw : publicUserIds) {
            // 空白号对不上账号，丢掉以免占名额。
            if (raw == null || raw.isBlank()) {
                continue;
            }
            ids.add(raw.strip());
            // 一次最多 50 个，多出来的本轮不查，避免批量接口被打成全表。
            if (ids.size() >= PROFILE_LIMIT) {
                break;
            }
        }
        return List.copyOf(ids);
    }
}
