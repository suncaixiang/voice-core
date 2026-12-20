package com.voice.config.service;

import com.voice.config.model.ConfigChange;
import com.voice.common.api.OffsetPage;
import com.voice.config.dataobject.CountryDO;
import com.voice.config.model.CountryItem;
import com.voice.config.model.CountryQuery;
import com.voice.config.model.command.CountryCommand;

import java.util.List;

/**
 * 国家配置。停用即可，不提供物理删除。
 *
 * @author scx
 */
public interface CountryService {
    /**
     * 按名称、二位代码、区号和启用状态分页。直接查库，包含停用的国家。
     *
     * @param query 筛选和分页
     * @return 当前页
     */
    OffsetPage<CountryDO> page(CountryQuery query);

    /**
     * 读取一条。没有这条记录时拒绝。
     *
     * @param id 主键
     * @return 国家
     */
    CountryDO get(long id);

    /**
     * 新增一个国家，并清掉启用列表缓存。
     *
     * @param command 国家
     * @return 新主键
     */
    long create(CountryCommand command);

    /**
     * 修改一个国家，并清掉启用列表缓存。flagKey 为空时保留原图。
     *
     * @param id      主键
     * @param command 要写入的字段
     */
    ConfigChange<CountryCommand> update(long id, CountryCommand command);

    /**
     * 启用国家列表。先读缓存，没有缓存时再读库。
     *
     * @return 按 sort 从小到大
     */
    List<CountryItem> enabled();

    /**
     * 二位代码是否是启用国家。资料校验用这一份缓存。
     *
     * @param alpha2 二位代码
     * @return 启用时为 true
     */
    boolean enabled(String alpha2);
}
