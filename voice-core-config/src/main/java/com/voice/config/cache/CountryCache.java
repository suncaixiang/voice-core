package com.voice.config.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.voice.common.bean.ObjectUtils;
import com.voice.config.dao.CountryMapper;
import com.voice.config.model.CountryItem;
import com.voice.infrastructure.redis.RedisObjectCache;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 启用国家缓存。App 和资料校验共用，后台保存后切换版本。
 *
 * @author scx
 */
@Component
public class CountryCache {
    /** 启用国家列表，空列表同样缓存。 */
    static final String KEY = "config:countries";
    /** 保留反序列化时的国家元素类型。 */
    private static final TypeReference<List<CountryItem>> LIST = new TypeReference<>() {
    };
    /** App 和后台共用同一版本的国家列表。 */
    @Resource
    private RedisObjectCache cache;
    /** 回源时只查询已启用的国家。 */
    @Resource
    private CountryMapper countries;

    /**
     * 取出启用国家。没有缓存时从数据库装入。
     *
     * @return 按 sort 从小到大。没有启用国家时为空列表
     */
    public List<CountryItem> enabled() {
        return cache.getOrLoad(KEY, LIST, this::load);
    }

    /**
     * 国家已经改过，丢掉缓存。下一次读取再装入。
     */
    public void clear() {
        cache.clear(KEY);
    }

    /** 缓存领域对象，避免向调用方暴露数据库实体。 */
    private List<CountryItem> load() {
        return ObjectUtils.convertList(countries.listEnabled(), CountryItem.class);
    }
}
