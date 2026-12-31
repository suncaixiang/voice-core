package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.dao.UserIdentityMapper;
import com.voice.user.enums.LoginMethod;
import com.voice.user.manager.IdentityTokenManager;
import com.voice.user.manager.LoginSessions;
import com.voice.user.model.IdentityBinding;
import com.voice.user.service.AccountIdentityService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * 正式账号的绑定管理。用户行锁保护最后一个平台，平台身份唯一键保护跨账号归属。
 *
 * @author scx
 */
@Service
public class AccountIdentityServiceImpl implements AccountIdentityService {
    /** 平台身份归属及本人绑定。 */
    private final UserIdentityMapper identities;
    /** 和首次注册共用插入逻辑，与正式登录共用账号锁。 */
    private final AccountIdentitySupport support;
    /** 仅信任服务端验证得到的平台用户号。 */
    private final IdentityTokenManager tokens;
    /** 平台授权和等待账号锁期间，原设备可能已被顶替。 */
    private final LoginSessions sessions;
    /** 第三方校验在事务外执行，插入冲突回滚后才能读取获胜的绑定。 */
    private final TransactionTemplate transactions;

    /** 绑定和解绑在同一业务库中按账号串行，锁内读取已提交的最新归属。 */
    AccountIdentityServiceImpl(UserIdentityMapper identities, AccountIdentitySupport support,
                              IdentityTokenManager tokens, LoginSessions sessions,
                              @Qualifier("userTransactionManager") PlatformTransactionManager manager) {
        this.identities = identities;
        this.support = support;
        this.tokens = tokens;
        this.sessions = sessions;
        transactions = new TransactionTemplate(manager);
        transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public List<IdentityBinding> list(String userId) {
        var methods = identities.listProviders(userId);
        // 数据库顺序和绑定时间不影响客户端平台顺序。
        return LoginMethod.PROVIDERS.stream().map(method -> {
            boolean bound = methods.contains(method);
            return new IdentityBinding(method, bound, bound && hasOtherProvider(methods, method));
        }).toList();
    }

    @Override
    public void bind(String userId, String sessionId, LoginMethod method, String identityToken) {
        method.requireProvider();
        // 平台网络调用不能占用数据库连接或账号行锁。
        var verified = tokens.verify(method, identityToken);
        try {
            transactions.executeWithoutResult(tx -> {
                lockCurrent(userId, sessionId);
                if (!alreadyBound(userId, method, verified.subject())) {
                    support.bind(userId, method, verified.subject(), verified.email());
                }
            });
        } catch (DuplicateKeyException ex) {
            // 不同用户锁定各自的账号后仍可能抢同一身份。只复核归属，绝不切换到获胜账号。
            if (!alreadyBound(userId, method, verified.subject())) {
                throw new BizException(ErrorCode.BUSY, ErrorCode.BUSY.message(), ex);
            }
        }
    }

    /** 先检查全局身份归属，再检查本人该平台的名额。已封禁用户的绑定也不能被转移。 */
    private boolean alreadyBound(String userId, LoginMethod method, String subject) {
        var owner = identities.getByProvider(method.name(), subject);
        if (owner != null) {
            if (!userId.equals(owner.userId())) {
                throw new BizException(ErrorCode.IDENTITY_IN_USE);
            }
            return true;
        }
        if (identities.listProviders(userId).contains(method)) {
            throw new BizException(ErrorCode.IDENTITY_ALREADY_BOUND);
        }
        return false;
    }

    @Override
    public void unbind(String userId, String sessionId, LoginMethod method) {
        method.requireProvider();
        transactions.executeWithoutResult(tx -> {
            lockCurrent(userId, sessionId);
            var methods = identities.lockProviders(userId);
            // 已解除的请求允许重试，最后一个有效登录方式不能删除。
            if (!methods.contains(method)) {
                return;
            }
            if (!hasOtherProvider(methods, method)) {
                throw new BizException(ErrorCode.IDENTITY_LAST_REQUIRED);
            }
            identities.deleteProvider(userId, method.name());
        });
    }

    /** 展示和锁内复核都要求另有可登录的第三方平台，游客记录或同平台重复行不能作为备用方式。 */
    private static boolean hasOtherProvider(List<LoginMethod> methods, LoginMethod method) {
        return LoginMethod.PROVIDERS.stream().anyMatch(other -> other != method && methods.contains(other));
    }

    /** 先取账号锁再复核会话，拒绝等待期间已退出或被顶替的旧请求。 */
    private void lockCurrent(String userId, String sessionId) {
        support.lockRegular(userId);
        if (sessionId == null || !sessions.matchesCurrent(userId, sessionId)) {
            throw new BizException(ErrorCode.SESSION_REVOKED);
        }
    }
}
