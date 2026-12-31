package com.voice.user.im.service.impl;

import com.voice.common.text.AppClock;
import com.voice.common.transaction.AfterCommit;
import com.voice.infrastructure.agora.AgoraChatClient;
import com.voice.infrastructure.redis.DistributedLockExecutor;
import com.voice.user.dao.UserBlacklistMapper;
import com.voice.user.im.ImUserIds;
import com.voice.user.im.dao.ImBlacklistTaskMapper;
import com.voice.user.im.dao.UserImAccountMapper;
import com.voice.user.im.dataobject.UserImAccountDO;
import com.voice.user.manager.CommittedTasks;
import com.voice.user.model.AccountCancelledEvent;
import com.voice.user.model.UserBlacklistChangedEvent;
import jakarta.annotation.Resource;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 业务库记录双方各自的操作，声网负责拦截两个方向的直接消息。
 *
 * @author scx
 */
@Service
public class ImBlacklistSync {
    /** 只记录任务编号和错误类型。 */
    private static final Logger LOG = LoggerFactory.getLogger(ImBlacklistSync.class);
    /** 双向互动限制。 */
    @Resource
    private UserBlacklistMapper blocks;
    /** IM 注册结果。 */
    @Resource
    private UserImAccountMapper accounts;
    /** 可恢复的待办。 */
    @Resource
    private ImBlacklistTaskMapper tasks;
    /** 复用已有 IM 工作线程。 */
    @Resource
    private CommittedTasks worker;
    /** 每对用户单独互斥。 */
    @Resource
    private RedissonClient redis;
    /** 远端接口。 */
    @Resource
    private AgoraChatClient chat;

    /** 首次拉黑和最后解除才改变声网限制。 */
    @EventListener
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.MANDATORY)
    public void changed(UserBlacklistChangedEvent event) {
        if (event.restrictionChanged()) {
            schedule(event.userId(), event.targetUserId());
        }
    }

    /** 注册结果与已有拉黑补同步同事务提交，覆盖未开通 IM 和游客升级。 */
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.REQUIRES_NEW,
            isolation = Isolation.READ_COMMITTED)
    public void registered(UserImAccountDO row, String uuid) {
        if (accounts.markRegistered(row.getId(), uuid, AppClock.now()) == 1) {
            for (String peer : blocks.peers(row.getUserId())) {
                schedule(row.getUserId(), peer);
            }
        }
    }

    /** 注销终止同步，不作为解除操作。 */
    @EventListener
    public void cancelled(AccountCancelledEvent event) {
        tasks.clear(event.userId());
    }

    /** 个人拉黑不触发任何补注册。 */
    private void schedule(String actor, String peer) {
        boolean smaller = actor.compareTo(peer) < 0;
        String low = smaller ? actor : peer;
        String high = smaller ? peer : actor;
        if (tasks.registered(low, high).size() == 2) {
            tasks.replace(low, high, AppClock.now());
            AfterCommit.recoverable(() -> worker.register(() -> sync(low, high)),
                    ex -> LOG.warn("声网黑名单等待补偿 type={}", ex.getClass().getSimpleName()));
        }
    }

    /** 线程池已满时保留待办，下轮继续。 */
    public void flush() {
        int capacity = Math.min(50, worker.registrationCapacity());
        if (capacity > 0) {
            for (var task : tasks.due(AppClock.now(), capacity)) {
                if (!worker.register(() -> sync(task.lowerUserId(), task.higherUserId()))) {
                    break;
                }
            }
        }
    }

    /** 网络调用在提交后执行，按用户对加锁，旧执行不能删除新任务。 */
    void sync(String low, String high) {
        DistributedLockExecutor.tryExecute(redis, "voice:im:block:" + low + ":" + high, () -> {
            var task = tasks.current(low, high);
            if (task == null) {
                return false;
            }
            try {
                String first = ImUserIds.of(low);
                String second = ImUserIds.of(high);
                if (blocks.restricted(low, high)) {
                    chat.block(first, second);
                    chat.block(second, first);
                } else {
                    chat.unblock(first, second);
                    chat.unblock(second, first);
                }
                tasks.complete(task.id());
                return true;
            } catch (RuntimeException ex) {
                tasks.delay(task.id(), AppClock.now().plusSeconds(30));
                LOG.warn("声网黑名单等待补偿 id={} type={}", task.id(), ex.getClass().getSimpleName());
                return false;
            }
        }, () -> false);
    }
}
