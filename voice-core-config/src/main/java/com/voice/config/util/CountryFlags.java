package com.voice.config.util;

import com.voice.config.model.CountryItem;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 按页索引启用国家的国旗，房间和用户列表共用同一套匹配规则。
 *
 * @author scx
 */
public final class CountryFlags {
    /** 国家二位代码到公开图片对象键。 */
    private final Map<String, String> keys;

    /** 每页读取一次启用国家，缺图的国家仍保留原业务资料。 */
    public CountryFlags(List<CountryItem> enabled) {
        keys = enabled.stream()
                .filter(country -> country.getFlagKey() != null && !country.getFlagKey().isBlank())
                .collect(Collectors.toMap(CountryItem::getAlpha2, CountryItem::getFlagKey));
    }

    /** 历史资料的大小写和首尾空格不影响国旗匹配。 */
    public String key(String code) {
        return code == null ? null : keys.get(code.strip().toUpperCase(Locale.ROOT));
    }
}
