package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserIdentityMapper;
import com.voice.user.enums.AccountType;
import com.voice.user.im.ImUserIds;
import com.voice.user.im.dao.UserImAccountMapper;
import com.voice.user.model.AccountCancelledEvent;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 注销账号、释放绑定并在同一个业务库事务中清理用户和房间关系。
 *
 * @author scx
 */
@Service
class AccountCancellationService {
    /** 账号及关联用户行锁。 */
    private final UserAccountMapper accounts;
    /** 平台登录身份。 */
    private final UserIdentityMapper identities;
    /** 注销时持久化声网删除待办。 */
    private final UserImAccountMapper imAccounts;
    /** 用户双向关系和数量。 */
    private final UserRelationCleanupService relations;
    /** 同步通知房间模块，监听失败必须回滚。 */
    private final ApplicationEventPublisher events;
    /** 锁冲突时每轮均从新事务开始。 */
    private final TransactionTemplate transactions;

    /** 统一使用用户业务库，等待行锁后读取刚提交的关系。 */
    AccountCancellationService(UserAccountMapper accounts, UserIdentityMapper identities, UserImAccountMapper imAccounts,
                               UserRelationCleanupService relations, ApplicationEventPublisher events,
                               @Qualifier("userTransactionManager") PlatformTransactionManager manager) {
        this.accounts = accounts;
        this.identities = identities;
        this.imAccounts = imAccounts;
        this.relations = relations;
        this.events = events;
        transactions = new TransactionTemplate(manager);
        transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 与关注写入保持相同的加锁顺序和有限重试次数。 */
    void cancel(String userId, AccountType expectedType) {
        for (int attempt = 0; attempt < 3; attempt++) {
            // 事务外预取范围，避免候选查询被事务内的 MyBatis 一级缓存复用。
            List<String> ids = relations.affectedUsers(userId);
            try {
                transactions.executeWithoutResult(tx -> cancelLocked(userId, expectedType, ids));
                return;
            } catch (PessimisticLockingFailureException ex) {
                if (attempt == 2) {
                    throw new BizException(ErrorCode.BUSY, "注销操作繁忙，请稍后重试", ex);
                }
            }
        }
    }

    /** 关联账号按用户号有序分批加锁，返回本人的最新类型。 */
    private AccountType lockAccounts(String userId, List<String> ids) {
        AccountType type = null;
        for (int start = 0; start < ids.size(); start += 200) {
            var batch = ids.subList(start, Math.min(start + 200, ids.size()));
            for (var row : accounts.lockCancellationAccounts(batch)) {
                if (userId.equals(row.getUserId())) {
                    type = AccountType.valueOf(row.getAccountType());
                }
            }
        }
        return type;
    }

    /** 已注销账号直接结束，只有首次状态变更才允许清理关系、记录流水。 */
    private void cancelLocked(String userId, AccountType expectedType, List<String> ids) {
        AccountType type = lockAccounts(userId, ids);
        // 认证后等待账号行锁期间可能已经转正，旧游客请求不得删除正式账号及新绑定。
        if (type != null && type != expectedType) {
            throw new BizException(ErrorCode.CONFLICT);
        }
        if (type == null || accounts.cancel(userId, AppClock.now()) == 0) {
            return;
        }
        // 取得本人行锁以后不会再产生新关系。遇到未锁定的关联用户必须重新排序，不能逆序补锁。
        if (!ids.equals(relations.affectedUsers(userId))) {
            throw new PessimisticLockingFailureException("注销期间关注关系发生变化");
        }
        identities.deleteByUserId(userId);
        relations.clear(userId, ids);
        if (type == AccountType.REGULAR) {
            imAccounts.scheduleDeletion(userId, ImUserIds.of(userId));
        }
        events.publishEvent(new AccountCancelledEvent(userId));
    }
}
