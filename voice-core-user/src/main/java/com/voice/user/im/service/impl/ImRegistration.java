package com.voice.user.im.service.impl;

import com.voice.infrastructure.agora.AgoraChatClient;
import com.voice.infrastructure.agora.model.AgoraChatUser;
import com.voice.infrastructure.redis.DistributedLockExecutor;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.AccountStatus;
import com.voice.user.im.ImUserIds;
import com.voice.user.im.dao.UserImAccountMapper;
import com.voice.user.im.dataobject.UserImAccountDO;
import com.voice.user.im.enums.ImRegisterStatus;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/**
 * 登记 IM 账号并按用户号串行注册，凭证与补偿共用注册结果。
 *
 * @author scx
 */
@Component
class ImRegistration {
    /** 注册失败只打 username。 */
    private static final Logger LOG = LoggerFactory.getLogger(ImRegistration.class);
    /** 即时注册和定时补偿按同一用户号互斥。 */
    private static final String LOCK_PREFIX = "voice:im:register:user:";
    /** 持有用户级锁后复核账号资格，避免迟到任务把注销账号补回。 */
    @Resource
    private UserAccountMapper users;

    /** 注册成功和已有个人拉黑一并提交。 */
    @Resource
    private ImBlacklistSync restrictions;
    /** 本地 IM 账号。 */
    @Resource
    private UserImAccountMapper accounts;

    /** 按用户号互斥远端注册。 */
    @Resource
    private org.redisson.api.RedissonClient redis;

    /** 声网 REST。 */
    @Resource
    private AgoraChatClient chat;

    /**
     * 没有行就插入 PENDING。唯一键冲突时改读已有行。
     */
    UserImAccountDO insertPending(String userId) {
        UserImAccountDO existing = accounts.getByUserId(userId);
        // 已有行就沿用，避免同一用户再插一行。
        if (existing != null) {
            return existing;
        }
        UserImAccountDO row = new UserImAccountDO();
        row.setUserId(userId);
        row.setImUserId(ImUserIds.of(userId));
        row.setRegisterStatus(ImRegisterStatus.PENDING.name());
        try {
            accounts.insert(row);
            return row;
        } catch (DuplicateKeyException ex) {
            // 并发注册会同时插入，冲突后读已经落库的那一行。
            return accounts.getByUserId(userId);
        }
    }

    /** 已通过正式账号校验的入口可补建本地记录。争用时只读对方已提交的结果。 */
    UserImAccountDO registerRemote(String userId) {
        return DistributedLockExecutor.tryExecute(redis, LOCK_PREFIX + userId, () -> {
            // 即时补注册可能排在注销删除之后，插入本地记录前必须复核。
            var account = users.getByUserId(userId);
            if (account == null || AccountStatus.CANCELLED.matches(account.getStatus())
                    || !AccountType.REGULAR.matches(account.getAccountType())) {
                return null;
            }
            // 等待锁期间可能已经注册或终止，不能重复调用声网。
            UserImAccountDO row = insertPending(userId);
            return row != null && pending(row) ? saveRemote(row) : row;
        }, () -> accounts.getByUserId(userId));
    }

    /** 处理单条待办，锁内读取最新状态，迟到的补注册可能已经转为删除。 */
    void processPending(String userId) {
        DistributedLockExecutor.tryExecute(redis, LOCK_PREFIX + userId, () -> {
            UserImAccountDO row = accounts.getByUserId(userId);
            if (row != null && ImRegisterStatus.DELETE_PENDING.matches(row.getRegisterStatus())) {
                deleteRemote(row);
            } else if (row != null && pending(row)) {
                retryLocked(row);
            }
            return null;
        }, () -> null);
    }

    /** 补偿任务只有用户号，持锁后再读取该用户当前的账号类型。 */
    private void retryLocked(UserImAccountDO row) {
        var account = users.getByUserId(row.getUserId());
        if (account == null) {
            LOG.warn("IM 补偿未找到业务账号 userId={}", row.getUserId());
            return;
        }
        // 游客无需等声网配置就绪，终止状态同时记录了跳过原因。
        if (AccountType.GUEST.matches(account.getAccountType())) {
            accounts.markGuestSkipped(row.getId());
            return;
        }
        if (!AccountType.REGULAR.matches(account.getAccountType())) {
            LOG.warn("IM 补偿账号类型异常 userId={}", row.getUserId());
            return;
        }
        if (AccountStatus.CANCELLED.matches(account.getStatus())) {
            // 兼容已注销但仍滞留在补注册队列的正式账号。
            accounts.scheduleDeletion(row.getUserId(), row.getImUserId());
            deleteRemote(row);
            return;
        }
        saveRemote(row);
    }

    /** 删除接口将声网 404 当作成功，远端失败时保留本地待办。 */
    private void deleteRemote(UserImAccountDO row) {
        if (!chat.ready()) {
            return;
        }
        String username = row.getImUserId();
        try {
            chat.disconnect(username);
        } catch (RuntimeException ex) {
            // 强退失败仍须尝试删除远端用户。
            LOG.warn("声网 Chat 注销强退失败 username={}", username);
        }
        try {
            chat.delete(username);
            accounts.deleteById(row.getId());
        } catch (RuntimeException ex) {
            LOG.warn("声网 Chat 删除待重试 username={}", username);
        }
    }

    /** 与补偿扫描的可执行状态保持一致，终止或未知状态均不执行注册。 */
    static boolean pending(UserImAccountDO row) {
        return ImRegisterStatus.PENDING.matches(row.getRegisterStatus())
                || ImRegisterStatus.FAILED.matches(row.getRegisterStatus());
    }

    /** 调声网注册，凭证只使用本地已确认的结果。 */
    private UserImAccountDO saveRemote(UserImAccountDO row) {
        // 配置未就绪时留给后续补偿，禁止发起无效的远程调用。
        if (!chat.ready()) {
            return row;
        }
        String username = row.getImUserId();
        try {
            AgoraChatUser remote = chat.register(username);
            String uuid = remote == null || remote.uuid() == null ? "" : remote.uuid();
            restrictions.registered(row, uuid);
            return accounts.getByUserId(row.getUserId());
        } catch (RuntimeException ex) {
            // 远端或回写失败后仍可补偿，条件更新不能覆盖其他线程已提交的状态。
            accounts.markFailed(row.getId());
            LOG.warn("声网 Chat 注册失败 username={}", username);
            return null;
        }
    }
}
