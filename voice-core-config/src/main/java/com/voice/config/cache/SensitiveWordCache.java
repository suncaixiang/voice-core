package com.voice.config.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.voice.common.text.Texts;
import com.voice.config.dao.SensitiveWordMapper;
import com.voice.infrastructure.redis.RedisObjectCache;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

/**
 * 屏蔽词缓存。APP 和后台共用这一份，增删改之后清掉。
 *
 * @author scx
 */
@Component
public class SensitiveWordCache {
    /** 清洗后的词库，长词在前。 */
    static final String KEY = "user:sensitive-words";
    /** 按字符串列表恢复已清洗的屏蔽词。 */
    private static final TypeReference<List<String>> LIST = new TypeReference<>() {
    };
    /** 旧的按行拼接值无法解码时自动回源。 */
    @Resource
    private RedisObjectCache cache;
    /** 缓存失效后通知全站客户端更新。 */
    @Resource
    private SensitiveWordPublisher publisher;
    /** 回源读取尚未清洗的原始词库。 */
    @Resource
    private SensitiveWordMapper words;

    /**
     * 取出匹配用的词。没有缓存或内容不是 JSON 时从数据库装入。
     *
     * @return 按长度从长到短排好的词
     */
    public List<String> words() {
        return cache.getOrLoad(KEY, LIST, this::load);
    }

    /**
     * 词库已经改过，丢掉缓存。下一次匹配再读库。
     */
    public void clear() {
        // 首次或重试切换成功后才允许客户端重新拉取，避免读到旧词库。
        cache.clear(KEY, publisher::changed);
    }

    /**
     * 装入全部屏蔽词。去掉空白和换行，重复的只留一条，长的排在前面。
     */
    private List<String> load() {
        return words.listWords().stream()
                .map(Texts::clean)
                // 清洗后没有内容的词不能进匹配，空词会在任意位置命中。
                .filter(word -> word != null)
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
    }
}
