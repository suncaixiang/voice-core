package com.voice.config.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.voice.common.bean.ObjectUtils;
import com.voice.config.dao.BannerMapper;
import com.voice.config.model.BannerItem;
import com.voice.infrastructure.redis.RedisObjectCache;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 按位置缓存已启用的 Banner。空列表也写入。到开始或结束时间时不用等后台再保存，读取方按 GMT+3 再滤一遍。
 *
 * @author scx
 */
@Component
public class BannerCache {
    /** 位置缓存键前缀。后面接 HOME 或 DISCOVER。 */
    private static final String PREFIX = "config:banners:";
    /** 保留 Banner 元素类型及生效时间字段。 */
    private static final TypeReference<List<BannerItem>> LIST = new TypeReference<>() {
    };
    /** 按位置管理版本和有效期。 */
    @Resource
    private RedisObjectCache cache;
    /** 启用 Banner 的数据库读取。 */
    @Resource
    private BannerMapper banners;

    /**
     * 取出某个位置全部启用的 Banner。没有缓存时从数据库装入。
     *
     * @param placement HOME 或 DISCOVER
     * @return 按 sort、主键从小到大。没有启用记录时为空列表
     */
    public List<BannerItem> enabled(String placement) {
        return cache.getOrLoad(key(placement), LIST, () -> load(placement));
    }

    /**
     * 这个位置的 Banner 已经改过，丢掉缓存。下一次读取再装入。
     *
     * @param placement HOME 或 DISCOVER
     */
    public void clear(String placement) {
        cache.clear(key(placement));
    }

    /**
     * 缓存键。只接受已经校验过的位置名。
     *
     * @param placement HOME 或 DISCOVER
     * @return Redis 键
     */
    static String key(String placement) {
        return PREFIX + placement;
    }

    /**
     * 从数据库装入这个位置全部启用的 Banner。
     */
    private List<BannerItem> load(String placement) {
        return ObjectUtils.convertList(banners.listEnabled(placement), BannerItem.class);
    }
}
