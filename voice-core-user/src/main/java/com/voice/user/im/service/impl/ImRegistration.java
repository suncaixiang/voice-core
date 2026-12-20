package com.voice.user.im.service.impl;

import com.voice.common.text.AppClock;
import com.voice.infrastructure.agora.AgoraChatClient;
import com.voice.infrastructure.agora.model.AgoraChatUser;
import com.voice.infrastructure.redis.DistributedLockExecutor;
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

    /**
     * 本地没有行就先插 PENDING。远端成功则写 uuid。
     *
     * @return 已经 REGISTERED
     */
    boolean registerRemote(String userId) {
        // 凭证和定时补偿共用用户锁，争用时只能读已有注册结果。
        return DistributedLockExecutor.tryExecute(redis, "voice:im:register:user:" + userId,
                () -> registerLocked(userId), () -> registered(accounts.getByUserId(userId)));
    }

    /** 持有目标账号的注册锁时执行。 */
    private boolean registerLocked(String userId) {
        UserImAccountDO row = insertPending(userId);
        // 已经注册就不再打声网。声网没配好时只留 PENDING，等定时任务补。
        if (registered(row) || !chat.ready()) {
            return registered(row);
        }
        return saveRemote(userId, row);
    }

    /**
     * 调声网注册并回写本地。
     */
    private boolean saveRemote(String userId, UserImAccountDO row) {
        String username = row == null ? ImUserIds.of(userId) : row.getImUserId();
        try {
            AgoraChatUser remote = chat.register(username);
            String uuid = remote == null || remote.uuid() == null ? "" : remote.uuid();
            // 没有本地主键就无法回写，只能靠再读确认是否已经是 REGISTERED。
            if (row != null && row.getId() != null) {
                accounts.markRegistered(row.getId(), uuid, AppClock.now());
            }
            return registered(accounts.getByUserId(userId));
        } catch (RuntimeException ex) {
            // 远端失败把行标成 FAILED，定时任务才会再扫到，不能停在 PENDING 被漏掉。
            if (row != null && row.getId() != null) {
                accounts.markFailed(row.getId());
            }
            LOG.warn("声网 Chat 注册失败 username={}", username);
            return false;
        }
    }

    /**
     * 本地已经是 REGISTERED。
     */
    private static boolean registered(UserImAccountDO row) {
        return row != null && ImRegisterStatus.REGISTERED.matches(row.getRegisterStatus());
    }
}
