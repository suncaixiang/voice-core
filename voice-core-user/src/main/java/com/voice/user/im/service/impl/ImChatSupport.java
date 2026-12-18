package com.voice.user.im.service.impl;

import com.voice.infrastructure.redis.DistributedLockExecutor;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.infrastructure.agora.AgoraChatClient;
import com.voice.infrastructure.agora.model.AgoraChatUser;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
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
 * 私聊对象校验和声网 IM 注册。
 *
 * @author scx
 */
@Component
public class ImChatSupport {
    /** 注册失败只打 username。 */
    private static final Logger LOG = LoggerFactory.getLogger(ImChatSupport.class);

    /** 本地 IM 账号。 */
    @Resource
    private UserImAccountMapper accounts;
    /** 按用户号互斥远端注册。 */
    @Resource
    private org.redisson.api.RedissonClient redis;
    /** 业务账号。 */
    @Resource
    private UserAccountMapper users;
    /** 声网 REST。 */
    @Resource
    private AgoraChatClient chat;

    /**
     * 对方 8 位号合法、不是自己，且必须是 NORMAL。注销当不存在。
     * 对方封禁或资料未完成都按不可私聊，不把对方状态暴露给发起者。
     */
    UserAccountDO requireChatTarget(UserAccountDO account, String targetUserId) {
        String userId = requirePublicUserId(targetUserId);
        // 和自己没有会话可建，提前拒绝，不必再查对方状态。
        if (userId.equals(account.getUserId())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不能和自己私聊");
        }
        UserAccountDO target = users.getByUserId(userId);
        // 注销账号仍占用户号，对发起者按不存在，避免还能点进已注销的人。
        if (target == null || target.getId() == null || AccountStatus.CANCELLED.matches(target.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        // 封禁和资料未完成都不暴露具体状态，统一按对方不可私聊。
        if (!AccountStatus.NORMAL.matches(target.getStatus())) {
            throw new BizException(ErrorCode.TARGET_USER_UNAVAILABLE);
        }
        return target;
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
     * 必须是 8 位数字展示号。
     */
    private static String requirePublicUserId(String targetUserId) {
        // 空号无法查账号，按参数错误而不是用户不存在。
        if (targetUserId == null || targetUserId.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST);
        }
        String userId = targetUserId.strip();
        // 展示号固定 8 位数字，其它形态一定对不上库里的用户。
        if (userId.length() != 8 || !digits(userId)) {
            throw new BizException(ErrorCode.BAD_REQUEST);
        }
        return userId;
    }

    /**
     * 是否全是数字。
     */
    private static boolean digits(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // 有一位不是数字就不是展示号，不必看完。
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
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
}
