package com.voice.room.service.impl;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.room.enums.RoomInfoField;
import com.voice.room.enums.RoomOperationType;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.user.service.MediaResourceService;
import com.voice.config.service.SensitiveWordService;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.voice.room.model.command.RoomInfoCommand;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.service.RoomInfoService;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 更新房间基础资料。
 *
 * @author scx
 */
@Service
public class RoomInfoServiceImpl implements RoomInfoService {
    /** 只推送真正发生变动的公开字段。 */
    @jakarta.annotation.Resource
    private RoomEventPublisher publisher;
    /** 复核操作权限。 */
    @Resource
    private RoomAccessPolicy access;
    /** 记录变更。 */
    @Resource
    private RoomOperationLogService history;
    /** 房间资料。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 校验封面。 */
    @Resource
    private MediaResourceService resources;
    /** 过滤文本。 */
    @Resource
    private SensitiveWordService sensitiveWords;
    /** 封面审核。 */
    @Resource
    private RoomCoverWriter covers;

    /** 文本预处理完成后才向用户库借用写连接。 */
    @Resource
    private PlatformTransactionManager userTransactionManager;

    /** 全量保存，未填写的可选字段清空。 */
    @Override
    public void update(RoomSessionCommand operator, RoomInfoCommand command) {
        String key = command.getCoverKey();
        if (key != null && key.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请上传封面");
        }
        var support = new RoomInfoSupport(resources, sensitiveWords);
        String original = RoomInfoSupport.historicalName(command.getRoomName());
        var next = new RoomInfoDO();
        next.setRoomNo(operator.roomNo());
        next.setRoomName(original == null ? support.name(command.getRoomName()) : original);
        next.setCoverKey(key);
        next.setIntroduction(support.introduction(command.getIntroduction()));
        next.setAnnouncement(support.announcement(command.getAnnouncement()));
        new TransactionTemplate(userTransactionManager).executeWithoutResult(tx -> save(operator, support, next, original));
    }

    /** 历史短房名只允许原样保留，等待行锁期间房名可能已经被他人修改。 */
    private RoomInfoDO lockForEdit(RoomSessionCommand operator, String original) {
        RoomInfoDO room = access.lockManagedRoom(operator);
        if (original != null && !original.equals(room.getRoomName())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "房间名称需要4到30个字符");
        }
        return room;
    }

    /** 按锁内最新值计算资料差异，变更记录和通知与资料更新同事务提交。 */
    private void save(RoomSessionCommand operator, RoomInfoSupport support, RoomInfoDO next, String original) {
        RoomInfoDO room = lockForEdit(operator, original);
        var cover = prepareCover(room, next, support);
        var changes = new Changes();
        changes.compare(RoomInfoField.ROOM_NAME, room.getRoomName(), next.getRoomName());
        changes.compare(RoomInfoField.INTRODUCTION, room.getIntroduction(), next.getIntroduction());
        changes.compare(RoomInfoField.ANNOUNCEMENT, room.getAnnouncement(), next.getAnnouncement());
        if (cover != null) {
            changes.cover(room.getCoverKey(), next.getCoverKey());
        }
        if (cover == null && changes.fields.isEmpty()) {
            return;
        }
        // 只用本次锁定行的原更新时间作为写入条件，新时间由数据库维护。
        next.setModified(room.getModified());
        if (rooms.updateInfo(next) != 1) {
            throw new BizException(ErrorCode.CONFLICT, "房间资料已更新，请刷新后重新编辑");
        }
        if (cover != null) {
            covers.submit(operator.userId(), room.getCoverKey(), cover);
        }
        history.record(room, operator.userId(), RoomOperationType.UPDATE_INFO, changes.before, changes.after);
        if (!changes.fields.isEmpty()) {
            publisher.changed(room.getRoomNo(), changes.fields.toArray(RoomInfoField[]::new));
        }
    }

    /** 省略封面时沿用锁内最新提交，其他编辑者无需取到待审原图键。 */
    private static MediaResourceDO prepareCover(RoomInfoDO room, RoomInfoDO next, RoomInfoSupport support) {
        String key = next.getCoverKey();
        if (key != null && !key.equals(room.getCoverKey())) {
            return support.requireUploadedCover(key);
        }
        if (room.getCoverKey() == null || room.getCoverKey().isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请上传封面");
        }
        next.setCoverKey(room.getCoverKey());
        return null;
    }

    /**
     * 在同一次比较中收集本次修改的审计差异及允许广播的字段。
     *
     * @author scx
     */
    private static final class Changes {
        /** 只用于操作日志的原图键，不能作为公开变更字段。 */
        private static final String COVER_KEY = "coverKey";
        /** 变更前的资料，仅写入操作日志。 */
        private final ObjectNode before = JsonNodeFactory.instance.objectNode();
        /** 变更后的资料，清空时保留显式的空值。 */
        private final ObjectNode after = JsonNodeFactory.instance.objectNode();
        /** 按比较顺序登记公开字段，不携带未经审核的值。 */
        private final List<RoomInfoField> fields = new ArrayList<>();

        /** 未修改的文本不记入日志和通知。 */
        void compare(RoomInfoField field, String previous, String current) {
            if (!Objects.equals(previous, current)) {
                before.put(field.getField(), previous);
                after.put(field.getField(), current);
                fields.add(field);
            }
        }

        /** 换图仅记录审计，审核结论改变公开图时再通知。 */
        void cover(String previous, String current) {
            before.put(COVER_KEY, previous);
            after.put(COVER_KEY, current);
        }
    }
}
