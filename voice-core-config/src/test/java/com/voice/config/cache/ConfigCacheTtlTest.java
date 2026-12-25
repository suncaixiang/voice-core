package com.voice.config.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.config.dao.BannerMapper;
import com.voice.config.dao.CountryMapper;
import com.voice.config.dao.SensitiveWordMapper;
import com.voice.config.dao.UserSettingMapper;
import com.voice.config.dataobject.UserSettingDO;
import com.voice.infrastructure.config.VoiceProperties;
import com.voice.infrastructure.redis.RedisObjectCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RBucket;
import org.redisson.api.RKeys;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.redisson.client.codec.Codec;
import org.redisson.codec.TypedJsonJacksonCodec;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证四类缓存按对象读写，保留有效期、版本隔离和事务提交后失效语义。
 *
 * @author scx
 */
class ConfigCacheTtlTest {
    /** 未配置时的缓存有效期。 */
    private static final Duration TEN_MINUTES = Duration.ofMinutes(10);
    /** 只模拟 Redis 命令，保留真实的对象缓存加载流程。 */
    private final RedissonClient redis = mock(RedissonClient.class);
    /** 检查传给 Redisson 的值仍是对象或列表。 */
    private final RBucket<Object> bucket = mock();
    /** 模拟提交后切换版本。 */
    private final RAtomicLong version = mock(RAtomicLong.class);
    /** 核对失效操作只删除已知的上一个版本。 */
    private final RKeys keys = mock(RKeys.class);
    /** 生产环境使用的配置默认值。 */
    private final VoiceProperties properties = new VoiceProperties();
    /** 使用真实加载器验证四个业务入口的接线。 */
    private final RedisObjectCache cache = new RedisObjectCache();

    /** 只为指定编解码器的调用提供桶，退回字符串缓存时测试应失败。 */
    @BeforeEach
    void setUp() {
        when(redis.getBucket(anyString(), any(TypedJsonJacksonCodec.class))).thenReturn(bucket);
        when(redis.getAtomicLong(anyString())).thenReturn(version);
        when(redis.getKeys()).thenReturn(keys);
        ReflectionTestUtils.setField(cache, "redis", redis);
        ReflectionTestUtils.setField(cache, "json", new ObjectMapper());
        ReflectionTestUtils.setField(cache, "properties", properties);
    }

    /** 非法有效期必须回退到十分钟，合法配置直接用于写入。 */
    @Test
    void ttlDefaultsToTenMinutesAndInvalidFallsBack() {
        assertEquals(TEN_MINUTES, properties.getCache().getTtl());
        properties.getCache().setTtl(null);
        assertEquals(TEN_MINUTES, properties.getCache().getTtl());
        properties.getCache().setTtl(Duration.ZERO);
        assertEquals(TEN_MINUTES, properties.getCache().getTtl());
        properties.getCache().setTtl(Duration.ofSeconds(-1));
        assertEquals(TEN_MINUTES, properties.getCache().getTtl());
        properties.getCache().setTtl(Duration.ofMinutes(3));
        cache.getOrLoad("k", String.class, () -> "ok");
        verify(bucket).set("ok", Duration.ofMinutes(3));
    }

    /** 旧查询回填时仍使用原桶，下一次读取固定访问新版本。 */
    @Test
    void staleFillCannotResurrectClearedValue() {
        RBucket<Object> next = mock();
        when(redis.getBucket(eq("k:v1"), any(Codec.class))).thenReturn(next);
        when(version.get()).thenReturn(0L, 1L);
        cache.getOrLoad("k", String.class, () -> {
            cache.clear("k");
            return "old";
        });
        assertEquals("new", cache.getOrLoad("k", String.class, () -> "new"));
        verify(bucket).set("old", TEN_MINUTES);
        verify(next).set("new", TEN_MINUTES);
        verify(keys).delete("k");
    }

    /** 提交前不改变版本，提交后只清除提交时的上一个版本。 */
    @Test
    void switchesVersionOnlyAfterCommit() {
        when(version.getAndIncrement()).thenReturn(3L);
        TransactionSynchronizationManager.initSynchronization();
        try {
            cache.clear("k");
            verifyNoInteractions(version, keys);
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(redis).getAtomicLong("k:version");
            verify(keys).delete("k:v3");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    /** 事务回滚时其他实例应能继续读原版本。 */
    @Test
    void rollbackPreservesCurrentVersion() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            cache.clear("k");
            TransactionSynchronizationManager.getSynchronizations().forEach(
                    task -> task.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
            verifyNoInteractions(version, keys);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    /** 数据源缺失不写空值，以免删除并发回填。 */
    @Test
    void skipsNullSource() {
        assertNull(cache.getOrLoad("k", String.class, () -> null));
        verify(bucket, never()).set(any(), any(Duration.class));
    }

    /** Redis 不可用时不能将系统故障当成坏缓存并发起数据库查询。 */
    @Test
    void propagatesRedisFailure() {
        CountryMapper mapper = mock(CountryMapper.class);
        CountryCache countries = bind(new CountryCache(), "countries", mapper);
        when(bucket.get()).thenThrow(new RedisException("offline"));
        assertThrows(RedisException.class, countries::enabled);
        verifyNoInteractions(mapper);
    }

    /** 国家空列表可缓存，后台清理必须指向国家键。 */
    @Test
    void countryCacheWritesWithTtlAndClearDeletes() {
        CountryMapper mapper = mock(CountryMapper.class);
        when(mapper.listEnabled()).thenReturn(List.of());
        CountryCache countries = bind(new CountryCache(), "countries", mapper);
        countries.enabled();
        countries.clear();
        verifyWriteAndClear(CountryCache.KEY, List.of());
    }

    /** Banner 使用按位置隔离的键。 */
    @Test
    void bannerCacheWritesWithTtlAndClearDeletes() {
        BannerMapper mapper = mock(BannerMapper.class);
        when(mapper.listEnabled("HOME")).thenReturn(List.of());
        BannerCache banners = bind(new BannerCache(), "banners", mapper);
        banners.enabled("HOME");
        banners.clear("HOME");
        verifyWriteAndClear(BannerCache.key("HOME"), List.of());
    }

    /** 单例配置应直接向 Redisson 传递设置对象。 */
    @Test
    void userSettingCacheWritesWithTtlAndClearDeletes() {
        UserSettingMapper mapper = mock(UserSettingMapper.class);
        UserSettingDO row = new UserSettingDO();
        row.setDeviceRegisterLimit(5);
        when(mapper.getSingleton()).thenReturn(row);
        UserSettingCache settings = bind(new UserSettingCache(), "settings", mapper);
        assertSame(row, settings.current());
        settings.clear();
        verifyWriteAndClear(UserSettingCache.KEY, row);
    }

    /** 保留缺少种子行时的业务错误，不能缓存一个空设置。 */
    @Test
    void missingSettingStillFails() {
        UserSettingCache settings = bind(new UserSettingCache(), "settings", mock(UserSettingMapper.class));
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class, settings::current).errorCode());
        verify(bucket, never()).set(any(), any(Duration.class));
    }

    /** 回源时清洗屏蔽词，缓存命中空列表时不再访问数据库。 */
    @Test
    void sensitiveWordCacheWritesWithTtlAndClearDeletes() {
        SensitiveWordMapper mapper = mock(SensitiveWordMapper.class);
        when(mapper.listWords()).thenReturn(List.of("词", "测试", "词", " "));
        when(bucket.get()).thenReturn(null, null, List.of());
        SensitiveWordCache words = bind(new SensitiveWordCache(), "words", mapper);
        var publisher = mock(SensitiveWordPublisher.class);
        ReflectionTestUtils.setField(words, "publisher", publisher);
        assertEquals(List.of("测试", "词"), words.words());
        assertEquals(List.of(), words.words());
        verify(mapper).listWords();
        // 同一列表类型多次访问只构造一次编解码器。
        var codecs = ArgumentCaptor.forClass(Codec.class);
        verify(redis, times(2)).getBucket(eq(SensitiveWordCache.KEY), codecs.capture());
        assertSame(codecs.getAllValues().getFirst(), codecs.getAllValues().getLast());
        words.clear();
        verify(publisher).changed();
        verify(bucket).set(List.of("测试", "词"), TEN_MINUTES);
        verify(keys).delete(SensitiveWordCache.KEY);
    }

    /** 各配置共用同一加载器，业务查询仍由对应的 Mapper 执行。 */
    private <T> T bind(T target, String field, Object mapper) {
        ReflectionTestUtils.setField(target, "cache", cache);
        ReflectionTestUtils.setField(target, field, mapper);
        return target;
    }

    /** 读写同一个类型化桶，清理时不影响其他配置。 */
    private void verifyWriteAndClear(String key, Object value) {
        verify(redis).getBucket(eq(key), any(TypedJsonJacksonCodec.class));
        verify(bucket).set(value, TEN_MINUTES);
        verify(keys).delete(key);
    }

    /** 版本提升失败可重试，清理旧桶失败不得再次推进版本。 */
    @Test
    void retriesVersionButNotCleanup() {
        when(version.getAndIncrement()).thenThrow(new RedisException("offline")).thenReturn(2L);
        when(keys.delete("k:v2")).thenThrow(new RedisException("offline"));
        cache.clear("k");
        verify(keys, org.mockito.Mockito.timeout(4000)).delete("k:v2");
        verify(version, times(2)).getAndIncrement();
    }

    /** 已开事务的未命中只能读本事务，不能污染新的公共缓存。 */
    @Test
    void transactionMissDoesNotPublishSnapshot() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertEquals("own", cache.getOrLoad("k", String.class, () -> "own"));
            verify(bucket, never()).set(any(), any(Duration.class));
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
