package com.voice.room.service.impl;

import com.voice.room.enums.RoomInfoField;
import com.voice.room.enums.RoomOperationType;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.model.RoomBackgroundView;
import com.voice.common.bean.ObjectUtils;
import com.voice.room.service.RoomBackgroundService;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.common.text.AppClock;
import jakarta.annotation.Resource;
import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageQuery;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.Texts;
import com.voice.room.dao.RoomBackgroundMapper;
import com.voice.room.dataobject.RoomBackgroundDO;
import com.voice.room.model.RoomBackgroundQuery;
import com.voice.room.model.command.RoomBackgroundCommand;
import com.voice.room.util.RoomBackgroundRules;
import com.voice.user.service.MediaResourceService;
import com.voice.user.util.AdminImages;

import java.util.List;

/**
 * 房间背景图库。停用不删除。
 *
 * @author scx
 */
@org.springframework.stereotype.Service
public class RoomBackgroundServiceImpl implements RoomBackgroundService {
    /** 只推送真正发生变动的公开字段。 */
    @jakarta.annotation.Resource
    private RoomEventPublisher publisher;
    /** 与本次写入同事务保存变更记录 */
    @jakarta.annotation.Resource
    private RoomOperationLogService history;
    /** 房间资料与当前背景。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 更换背景时校验操作者身份。 */
    @Resource
    private RoomAccessPolicy access;
    /** 图库。 */
    private final RoomBackgroundMapper backgrounds;
    /** 运营图必须已写入 media_resource。 */
    private final MediaResourceService resources;

    RoomBackgroundServiceImpl(RoomBackgroundMapper backgrounds, MediaResourceService resources) {
        this.backgrounds = backgrounds;
        this.resources = resources;
    }

    /**
     * 启用中的背景图。
     *
     * @return 图库
     */
    @Override
    public List<RoomBackgroundView> listEnabledBackgrounds() {
        return ObjectUtils.convertList(backgrounds.listEnabled(), RoomBackgroundView.class);
    }

    /** 建房和换图共用启用状态校验，保存图库中的原始对象键。 */
    @Override
    public String requireEnabledKey(String backgroundKey) {
        RoomBackgroundDO image = backgrounds.getEnabledByObjectKey(Texts.blankToNull(backgroundKey));
        // 图库查询后图片可能已停用，不能直接信任客户端传入的键。
        if (image == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "背景图不正确");
        }
        return image.getObjectKey();
    }

    /**
     * 背景图库分页。含停用。
     *
     * @param query 启用状态和分页
     * @return 当前页
     */
    @Override
    public OffsetPage<RoomBackgroundView> pageBackgrounds(RoomBackgroundQuery query) {
        // 后台可以不带查询对象，缺省看启用和停用。
        RoomBackgroundQuery condition = query == null ? new RoomBackgroundQuery() : query;
        int pageNo = PageQuery.page(condition.getPage());
        int pageSize = PageQuery.size(condition.getSize());
        Page<RoomBackgroundDO> result = backgrounds.page(new Page<>(pageNo, pageSize), enabledFilter(condition.getEnabled()));
        return new OffsetPage<>(ObjectUtils.convertList(result.getRecords(), RoomBackgroundView.class),
                result.getTotal(), pageNo, pageSize);
    }

    /**
     * 新增一条背景。对象键须已上传。
     *
     * @param command 名称、对象键、启用和排序
     * @return 新主键
     */
    @Override
    public long createBackground(RoomBackgroundCommand command) {
        RoomBackgroundDO row = RoomBackgroundRules.normalize(command);
        AdminImages.requireUploaded(resources, row.getObjectKey(), "背景图片不正确");
        backgrounds.insert(row);
        return row.getId();
    }

    /**
     * 修改一条背景。新对象键才再核运营图。
     *
     * @param id      主键
     * @param command 要写入的字段
     */
    @Override
    public void updateBackground(long id, RoomBackgroundCommand command) {
        // 没有可写字段时，不能把库里的行收成空。
        if (command == null) {
            throw new BizException(ErrorCode.BAD_REQUEST);
        }
        RoomBackgroundDO current = requireBackground(id);
        // 没传新对象键就沿用原图，不必再核一遍运营图。
        boolean replacing = command.getObjectKey() != null && !command.getObjectKey().isBlank();
        RoomBackgroundRules.keepOmitted(command, current);
        RoomBackgroundDO row = RoomBackgroundRules.normalize(command);
        row.setId(id);
        // 只有换成新图才核对 media_resource，原键在入库时已经核过。
        if (replacing) {
            AdminImages.requireUploaded(resources, row.getObjectKey(), "背景图片不正确");
        }
        backgrounds.update(row);
    }

    /**
     * 按主键读取图库。没有这条记录时拒绝。
     */
    private RoomBackgroundDO requireBackground(long id) {
        RoomBackgroundDO row = backgrounds.getById(id);
        // 主键对不上时更新会静默影响 0 行，这里直接拒绝。
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "背景不存在");
        }
        return row;
    }

    /**
     * 空状态表示不筛选。有值时只能是 0 或 1。
     */
    private static Integer enabledFilter(Integer enabled) {
        // 不传状态表示启用和停用都要，不能默认成只查启用。
        if (enabled == null) {
            return null;
        }
        // 库里只有 0 和 1，其他值筛出来一定是空页。
        if (enabled != 0 && enabled != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "启用状态不正确");
        }
        return enabled;
    }

    /** 房主或管理员更换当前房间的背景，图库记录保持不变。 */
    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void setBackground(RoomSessionCommand operator, String backgroundKey) {
        RoomInfoDO room = access.lockManagedRoom(operator);
        String key = requireEnabledKey(backgroundKey);
        // 同一张图重复提交仍成功，保留上一次实际修改的时间。
        if (key.equals(room.getBackgroundKey())) {
            return;
        }
        if (rooms.setBackground(room.getRoomNo(), key, AppClock.now()) == 0) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        history.recordField(room, operator.userId(), RoomOperationType.UPDATE_BACKGROUND,
                RoomInfoField.BACKGROUND_KEY, room.getBackgroundKey(), key);
        publisher.changed(room.getRoomNo(), RoomInfoField.BACKGROUND_KEY, RoomInfoField.BACKGROUND_URL);
    }
}
