package com.voice.config.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.voice.common.text.JsonUtils;
import com.voice.config.dao.BannerMapper;
import com.voice.config.dao.CountryMapper;
import com.voice.config.dao.SensitiveWordMapper;
import com.voice.config.dao.UserSettingMapper;
import com.voice.config.dataobject.BannerDO;
import com.voice.config.dataobject.UserSettingDO;
import com.voice.config.model.BannerItem;
import com.voice.config.model.CountryItem;
import com.voice.infrastructure.config.VoiceProperties;
import com.voice.infrastructure.redis.RedisObjectCache;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.redisson.Redisson;
import org.redisson.api.NameMapper;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 使用独立 Redis 验证四类配置的 Spring 装配、旧数据互读和版本切换。
 *
 * @author scx
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfSystemProperty(named = "voice.test.redis.port", matches = "[0-9]+")
class ConfigCacheRedisTest {
    /** 测试只替换数据库查询，保留实际缓存组件。 */
    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    /** 模拟旧实例使用的日期序列化配置。 */
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    /** 默认字符串编码用于模拟升级前的读写。 */
    private RedissonClient redis;

    /** 所有命令限定在本机指定实例和本次随机前缀内。 */
    @BeforeAll
    void connect() {
        Config config = new Config().setCodec(StringCodec.INSTANCE);
        config.useSingleServer().setAddress("redis://127.0.0.1:" + System.getProperty("voice.test.redis.port"))
                .setNameMapper(new TestKeys("test:config:" + UUID.randomUUID() + ":"));
        redis = Redisson.create(config);
        context.registerBean(RedissonClient.class, () -> redis);
        context.registerBean(ObjectMapper.class, () -> json);
        context.registerBean(CountryMapper.class, () -> mock(CountryMapper.class));
        context.registerBean(BannerMapper.class, () -> mock(BannerMapper.class));
        context.registerBean(SensitiveWordMapper.class, () -> mock(SensitiveWordMapper.class));
        context.registerBean(UserSettingMapper.class, () -> mock(UserSettingMapper.class));
        context.register(VoiceProperties.class, RedisObjectCache.class, BannerCache.class,
                CountryCache.class, UserSettingCache.class, SensitiveWordCache.class, SensitiveWordPublisher.class);
        context.refresh();
    }

    /** 清理本次测试写入的完整键并关闭测试连接。 */
    @AfterAll
    void disconnect() {
        try {
            if (redis != null && !redis.isShutdown()) {
                redis.getKeys().delete(CountryCache.KEY, BannerCache.key("HOME"), BannerCache.key("ROOM"),
                        SensitiveWordCache.KEY,
                        SensitiveWordCache.KEY + ":version", SensitiveWordCache.KEY + ":v1",
                        UserSettingCache.KEY, UserSettingCache.KEY + ":version", UserSettingCache.KEY + ":v1");
            }
        } finally {
            context.close();
        }
    }

    /** 旧设置直接命中，后台清理后回源写入新版本，旧实例仍能还原日期和空字段。 */
    @Test
    void readsLegacySettingsAndWritesVersionedBean() {
        UserSettingDO original = new UserSettingDO();
        original.setDeviceRegisterLimit(5);
        original.setCreated(LocalDateTime.of(2026, 12, 16, 10, 30));
        RBucket<String> legacy = redis.getBucket(UserSettingCache.KEY);
        legacy.set(JsonUtils.write(json, original));
        var cache = context.getBean(UserSettingCache.class);
        var mapper = context.getBean(UserSettingMapper.class);
        assertEquals(original, cache.current());
        verifyNoInteractions(mapper);

        cache.clear();
        assertFalse(legacy.isExists());
        original.setDeviceRegisterLimit(7);
        when(mapper.getSingleton()).thenReturn(original);
        assertEquals(original, cache.current());
        assertEquals(original, cache.current());
        verify(mapper).getSingleton();
        RBucket<String> next = redis.getBucket(UserSettingCache.KEY + ":v1");
        assertEquals(JsonUtils.write(json, original), next.get());
        long ttl = next.remainTimeToLive();
        assertTrue(ttl > 0 && ttl <= Duration.ofMinutes(10).toMillis());
    }

    /** 同一加载器连续读取不同类型的列表，不能把国家或 Banner 还原成 Map。 */
    @Test
    void keepsTypedListElementsAndBannerTimes() {
        var country = new CountryItem();
        country.setNumericCode("004");
        redis.<String>getBucket(CountryCache.KEY).set(JsonUtils.write(json, List.of(country)));
        assertEquals("004", context.getBean(CountryCache.class).enabled().getFirst().getNumericCode());
        verifyNoInteractions(context.getBean(CountryMapper.class));

        var banner = new BannerDO();
        banner.setStartAt(LocalDateTime.of(2026, 12, 16, 9, 30));
        banner.setJumpTarget("0123456");
        var mapper = context.getBean(BannerMapper.class);
        when(mapper.listEnabled("HOME")).thenReturn(List.of(banner));
        when(mapper.listEnabled("ROOM")).thenReturn(List.of());
        var cache = context.getBean(BannerCache.class);
        List<BannerItem> first = cache.enabled("HOME");
        // 房间页尚未配置时应返回空列表，不能复用首页的缓存。
        assertTrue(cache.enabled("ROOM").isEmpty());
        verify(mapper).listEnabled("ROOM");
        BannerItem hit = cache.enabled("HOME").getFirst();
        assertEquals(banner.getStartAt(), hit.getStartAt());
        assertEquals("0123456", hit.getJumpTarget());
        verify(mapper).listEnabled("HOME");
        String text = redis.<String>getBucket(BannerCache.key("HOME")).get();
        assertFalse(text.contains("@class"));
        assertEquals(first, JsonUtils.readOrNull(json, text, new TypeReference<List<BannerItem>>() { }));
    }

    /** 格式错误回源重建，合法空数组直接命中，不能误用旧的按行拼接格式。 */
    @Test
    void reloadsDamagedWordsButAcceptsEmptyList() throws InterruptedException {
        RBucket<String> legacy = redis.getBucket(SensitiveWordCache.KEY);
        legacy.set("敏感\n词");
        var mapper = context.getBean(SensitiveWordMapper.class);
        when(mapper.listWords()).thenReturn(List.of("测试"));
        var cache = context.getBean(SensitiveWordCache.class);
        assertEquals(List.of("测试"), cache.words());
        assertEquals("[\"测试\"]", legacy.get());
        legacy.set("[]");
        assertEquals(List.of(), cache.words());
        verify(mapper).listWords();
        // 收到变更信号后立即按正式读取路径查询，必须只能读到提交后的词库。
        var topic = redis.getTopic(SensitiveWordPublisher.CHANNEL);
        var signal = new java.util.concurrent.LinkedBlockingQueue<String>();
        int listener = topic.addListener(String.class, (channel, payload) -> signal.add(payload));
        try {
            when(mapper.listWords()).thenReturn(List.of("hello", "hi", "hi", " "));
            cache.clear();
            assertEquals(SensitiveWordCache.KEY, signal.poll(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(List.of("hello", "hi"), cache.words());
        } finally {
            topic.removeListener(listener);
        }
    }

    /**
     * 给固定业务键添加测试前缀，避免接触其他实例的数据。
     *
     * @author scx
     */
    private record TestKeys(String prefix) implements NameMapper {
        @Override
        public String map(String name) {
            return prefix + name;
        }

        @Override
        public String unmap(String name) {
            return name.startsWith(prefix) ? name.substring(prefix.length()) : name;
        }
    }

    /** 100 个请求同时冷启动，同版配置只加载一次。 */
    @Test
    void mergesConcurrentColdReads() throws Exception {
        var cache = context.getBean(RedisObjectCache.class);
        var loads = new java.util.concurrent.atomic.AtomicInteger();
        String key = "concurrent:" + UUID.randomUUID();
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = java.util.stream.IntStream.range(0, 100).mapToObj(index -> workers.submit(() -> {
                start.await();
                return cache.getOrLoad(key, String.class, () -> "value-" + loads.incrementAndGet());
            })).toList();
            start.countDown();
            for (var result : futures) {
                assertEquals("value-1", result.get(15, java.util.concurrent.TimeUnit.SECONDS));
            }
            assertEquals(1, loads.get());
        } finally {
            redis.getKeys().delete(key);
        }
    }
}
