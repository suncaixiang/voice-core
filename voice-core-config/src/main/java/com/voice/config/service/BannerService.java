package com.voice.config.service;

import com.voice.config.model.ConfigChange;
import com.voice.common.api.OffsetPage;
import com.voice.config.dataobject.BannerDO;
import com.voice.config.model.BannerItem;
import com.voice.config.model.BannerQuery;
import com.voice.config.model.command.BannerCommand;

import java.util.List;

/**
 * Banner 配置。停用即可，不提供物理删除。
 *
 * @author scx
 */
public interface BannerService {
    /**
     * 按位置和启用状态分页。直接查库，包含未生效和停用的记录。
     *
     * @param query 筛选和分页
     * @return 当前页
     */
    OffsetPage<BannerDO> page(BannerQuery query);

    /**
     * 读取一条。没有这条记录时拒绝。
     *
     * @param id 主键
     * @return Banner
     */
    BannerDO get(long id);

    /**
     * 新增一条 Banner，并清掉该位置的缓存。
     *
     * @param command Banner
     * @return 新主键
     */
    long create(BannerCommand command);

    /**
     * 修改一条 Banner。图片或跳转目标为空时保留原值，并清掉受影响位置的缓存。
     *
     * @param id      主键
     * @param command 要写入的字段
     */
    ConfigChange<BannerCommand> update(long id, BannerCommand command);

    /**
     * 某个位置当前生效的 Banner。先读缓存，再按 GMT+3 滤掉还没开始或已经结束的记录。
     *
     * @param placement 展示位置编码，见 {@link com.voice.config.enums.BannerPlacement}
     * @return 按 sort、主键从小到大
     */
    List<BannerItem> effective(String placement);
}
