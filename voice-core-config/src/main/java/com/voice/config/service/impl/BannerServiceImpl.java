package com.voice.config.service.impl;

import com.voice.config.model.ConfigChange;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageQuery;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.config.cache.BannerCache;
import com.voice.config.dao.BannerMapper;
import com.voice.config.dataobject.BannerDO;
import com.voice.config.enums.BannerPlacement;
import com.voice.config.model.BannerItem;
import com.voice.config.model.BannerPageQuery;
import com.voice.config.model.BannerQuery;
import com.voice.config.model.command.BannerCommand;
import com.voice.config.service.BannerService;
import com.voice.config.service.UsableUserIds;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Banner 配置。停用即可，不提供物理删除。
 *
 * @author scx
 */
@Service
public class BannerServiceImpl implements BannerService {
    /** Banner 表。 */
    @Resource
    private BannerMapper banners;
    /** 启用 Banner。增改后按位置清掉。 */
    @Resource
    private BannerCache cache;
    /** 个人主页要确认 8 位用户号仍可使用。 */
    @Resource
    private UsableUserIds users;

    /**
     * 按位置和启用状态分页。
     */
    @Override
    public OffsetPage<BannerDO> page(BannerQuery query) {
        int pageNo = PageQuery.page(query.getPage());
        int pageSize = PageQuery.size(query.getSize());
        Page<BannerDO> result = banners.page(new Page<>(pageNo, pageSize), condition(query));
        return new OffsetPage<>(result.getRecords(), result.getTotal(), pageNo, pageSize);
    }

    /**
     * 读取一条。没有这条记录时拒绝。
     */
    @Override
    public BannerDO get(long id) {
        return require(id);
    }

    /**
     * 写入一条 Banner，并清掉该位置的缓存。
     */
    @Override
    public long create(BannerCommand command) {
        BannerDO row = BannerRules.normalize(command, users);
        banners.insert(row);
        cache.clear(row.getPlacement());
        return row.getId();
    }

    /**
     * 修改一条 Banner。图片或跳转目标为空时保留原值。
     */
    @Override
    @org.springframework.transaction.annotation.Transactional(transactionManager = "userTransactionManager")
    public ConfigChange<BannerCommand> update(long id, BannerCommand command) {
        BannerDO current = banners.lockById(id);
        if (current == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "Banner不存在");
        }
        BannerRules.keepOmitted(command, current);
        BannerDO row = BannerRules.normalize(command, users);
        row.setId(id);
        banners.update(row);
        evict(current.getPlacement(), row.getPlacement());
        return new ConfigChange<>(current.clone(BannerCommand.class), row.clone(BannerCommand.class));
    }

    /**
     * 当前生效的 Banner。缓存里是启用记录，时间在这里按 GMT+3 再判断。
     */
    @Override
    public List<BannerItem> effective(String placement) {
        String code = BannerPlacement.parse(placement).name();
        return BannerWindow.keep(cache.enabled(code), AppClock.now());
    }

    /**
     * 把查询收成 Mapper 能用的条件。位置和启用状态不合法时拒绝。
     */
    private BannerPageQuery condition(BannerQuery query) {
        BannerPageQuery condition = new BannerPageQuery();
        condition.setPlacement(placementFilter(query.getPlacement()));
        condition.setEnabled(enabledFilter(query.getEnabled()));
        return condition;
    }

    /**
     * 按主键读取。没有这条记录时拒绝。
     */
    private BannerDO require(long id) {
        BannerDO row = banners.getById(id);
        // 更新和读取必须落在已有行上，主键不存在不能改出一条新的。
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "Banner 不存在");
        }
        return row;
    }

    /**
     * 清掉改过的位置。位置变了时，新旧两个键都删。
     */
    private void evict(String before, String after) {
        cache.clear(before);
        // 位置改了以后，旧位置的缓存还指着这条，两个键都要删。
        if (!before.equals(after)) {
            cache.clear(after);
        }
    }

    /**
     * 空位置表示不筛选。有值时必须是首页或发现页。
     */
    private static String placementFilter(String placement) {
        // 不传位置表示后台看全部位置。
        if (placement == null || placement.isBlank()) {
            return null;
        }
        return BannerPlacement.parse(placement).name();
    }

    /**
     * 空状态表示不筛选。有值时只能是 0 或 1。
     */
    private static Integer enabledFilter(Integer enabled) {
        // 不传状态含停用，不能默认成只查启用。
        if (enabled == null) {
            return null;
        }
        // 库里只有 0 和 1，其他值筛出来一定是空页。
        if (enabled != 0 && enabled != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "启用状态不正确");
        }
        return enabled;
    }
}
