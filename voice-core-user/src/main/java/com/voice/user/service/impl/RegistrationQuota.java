package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.config.service.UserSettingService;
import com.voice.infrastructure.redis.DistributedLockExecutor;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.ProfileOutcome;
import jakarta.annotation.Resource;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 完善资料时按设备和 IP 分别互斥，账号表始终是名额使用量的依据。
 *
 * @author scx
 */
@Component
class RegistrationQuota {
    /** 提交成功后的解锁异常不能转换成一次新的注册请求。 */
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(RegistrationQuota.class);
    /** 同一环境的所有实例必须竞争相同的两把锁。 */
    @Value("${voice.jobs.prefix:voice}")
    private String prefix;
    /** 共享注册互斥客户端。 */
    @Resource
    private RedissonClient redis;
    /** 只在取得两把锁后开启用户库事务。 */
    @Resource
    private PlatformTransactionManager userTransactionManager;
    /** 正式账号计数和状态迁移。 */
    @Resource
    private UserAccountMapper accounts;
    /** 运营配置的两个注册上限。 */
    @Resource
    private UserSettingService userSettings;

    /** 第二把锁争用时先释放设备锁再短暂退避，等待期间不持有 JDBC 连接。 */
    ProfileOutcome complete(String userId, Consumer<UserAccountDO> save) {
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt > 0) {
                LockSupport.parkNanos(30_000_000L);
            }
            UserAccountDO source = requireIncomplete(accounts.getByUserId(userId));
            String device = key("device", source.getRegisterDeviceId());
            String ip = key("ip", source.getRegisterIp());
            ProfileOutcome result = tryComplete(source, save, device, ip);
            if (result != null) {
                return result;
            }
        }
        throw new BizException(ErrorCode.BUSY);
    }

    /** 事务完成才释放两把锁，只有提交后的 Redis 故障允许保留已保存结果。 */
    private ProfileOutcome tryComplete(UserAccountDO source, Consumer<UserAccountDO> save, String device, String ip) {
        var committed = new java.util.concurrent.atomic.AtomicReference<ProfileOutcome>();
        try {
            return DistributedLockExecutor.tryExecute(redis, device, deviceHeld ->
                    DistributedLockExecutor.tryExecute(redis, ip, ipHeld -> {
                        ProfileOutcome result = finish(source, save, () -> deviceHeld.getAsBoolean() && ipHeld.getAsBoolean());
                        committed.set(result);
                        return result;
                    }, () -> null), () -> null);
        } catch (org.redisson.client.RedisException ex) {
            if (committed.get() == null) {
                throw ex;
            }
            LOG.warn("注册已提交，分布式锁释放异常 type={}", ex.getClass().getSimpleName());
            return committed.get();
        }
    }

    /** 锁内重新检查注册维度和最新已提交数量，维度变化时退出两把锁重新定位。 */
    private ProfileOutcome finish(UserAccountDO source, Consumer<UserAccountDO> save, BooleanSupplier held) {
        TransactionTemplate tx = new TransactionTemplate(userTransactionManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx.execute(status -> {
            UserAccountDO account = requireIncomplete(accounts.lockProfile(source.getUserId()));
            if (!source.getRegisterDeviceId().equals(account.getRegisterDeviceId())
                    || !source.getRegisterIp().equals(account.getRegisterIp())) {
                return null;
            }
            // 超限仍保存资料，只有两个维度都通过才迁移状态。
            ProfileOutcome result = check(account.getRegisterDeviceId(), account.getRegisterIp());
            save.accept(account);
            if (result == ProfileOutcome.DONE && accounts.completeProfile(account.getId(), AppClock.now()) != 1) {
                throw new BizException(ErrorCode.CONFLICT);
            }
            if (!held.getAsBoolean()) {
                throw new BizException(ErrorCode.BUSY);
            }
            return result;
        });
    }

    /** 创建未完善账号只预查名额，实际占用仍须在完成注册时持锁复核。 */
    void requireAvailable(String deviceId, String ip) {
        ProfileOutcome outcome = check(deviceId, ip);
        if (outcome == ProfileOutcome.DEVICE_LIMIT) {
            throw new BizException(ErrorCode.DEVICE_LIMIT);
        }
        if (outcome == ProfileOutcome.IP_LIMIT) {
            throw new BizException(ErrorCode.IP_LIMIT);
        }
    }

    /** 两个维度都超额时按产品规则优先返回设备限制。 */
    private ProfileOutcome check(String deviceId, String ip) {
        var setting = userSettings.get();
        if (accounts.countDeviceQuota(deviceId) >= setting.getDeviceRegisterLimit()) {
            return ProfileOutcome.DEVICE_LIMIT;
        }
        if (accounts.countIpQuota(ip) >= setting.getIpRegisterLimit()) {
            return ProfileOutcome.IP_LIMIT;
        }
        return ProfileOutcome.DONE;
    }

    /** 同一账号同时完善或注销时，后到的请求不能重复占用名额。 */
    static UserAccountDO requireIncomplete(UserAccountDO account) {
        if (account == null || !AccountType.REGULAR.matches(account.getAccountType())
                || !AccountStatus.INCOMPLETE.matches(account.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "当前账号不能完善资料");
        }
        return account;
    }

    /** 设备和 IP 各用独立命名空间，不在 Redis 键中暴露明文。 */
    private String key(String dimension, String value) {
        if (value == null || value.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "注册信息不完整");
        }
        try {
            byte[] bytes = value.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
            return prefix + ":register:quota:" + dimension + ":"
                    + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
