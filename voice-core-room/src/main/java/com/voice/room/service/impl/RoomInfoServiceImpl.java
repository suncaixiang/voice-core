package com.voice.room.service.impl;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomOperationType;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.user.service.MediaResourceService;
import com.voice.config.service.SensitiveWordService;
import com.voice.user.service.MediaReviewService;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.voice.room.model.command.RoomInfoCommand;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.service.RoomInfoService;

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
    private MediaReviewService reviews;

    /** 文本预处理完成后才向用户库借用写连接。 */
    @Resource
    private PlatformTransactionManager userTransactionManager;

    /** 全量保存，未填写的可选字段清空。 */
    @Override
    public void update(RoomSessionCommand operator, RoomInfoCommand command) {
        String key = command.getCoverKey();
        if (key == null || key.isBlank()) {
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

    /** 只依据本次锁内最新值判断权限、历史短名称、封面变更和日志差异。 */
    private void save(RoomSessionCommand operator, RoomInfoSupport support, RoomInfoDO next, String original) {
        RoomInfoDO room = access.lockManagedRoom(operator);
        if (original != null && !original.equals(room.getRoomName())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "房间名称需要4到30个字符");
        }
        String key = next.getCoverKey();
        var cover = key.equals(room.getCoverKey()) ? null : support.requireUploadedCover(key);
        var old = values(room);
        var updated = values(next);
        var changed = new java.util.ArrayList<String>();
        old.fieldNames().forEachRemaining(field -> {
            if (!old.get(field).equals(updated.get(field))) {
                changed.add(field);
            }
        });
        if (changed.isEmpty()) {
            return;
        }
        old.retain(changed);
        updated.retain(changed);
        // 只用本次锁定行的原更新时间作为写入条件，新时间由数据库维护。
        next.setModified(room.getModified());
        if (rooms.updateInfo(next) != 1) {
            throw new BizException(ErrorCode.CONFLICT, "房间资料已更新，请刷新后重新编辑");
        }
        if (cover != null) {
            changed.remove("coverKey");
            changed.add("coverUrl");
            reviews.runMachine(java.util.List.of(reviews.open(cover)));
        }
        history.record(room, operator.userId(), RoomOperationType.UPDATE_INFO, old, updated);
        publisher.changed(room.getRoomNo(), changed.toArray(String[]::new));
    }

    /** 仅允许记录四项资料，保留被清空字段的空值。 */
    private static ObjectNode values(RoomInfoDO room) {
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        result.put("roomName", room.getRoomName());
        result.put("coverKey", room.getCoverKey());
        result.put("introduction", room.getIntroduction());
        result.put("announcement", room.getAnnouncement());
        return result;
    }
}
