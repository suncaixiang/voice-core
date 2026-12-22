package com.voice.room.service.impl;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomInfoField;
import com.voice.room.enums.RoomOperationType;
import org.springframework.transaction.annotation.Transactional;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.enums.RoomSeatCount;
import com.voice.room.enums.RoomQueueMode;
import com.voice.room.enums.RoomSeatMode;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.service.RoomSeatSettingService;

/**
 * 独立修改房间麦位设置。
 *
 * @author scx
 */
@Service
public class RoomSeatSettingServiceImpl implements RoomSeatSettingService {
    /** 只推送真正发生变动的公开字段。 */
    @jakarta.annotation.Resource
    private RoomEventPublisher publisher;
    /** 复核操作权限。 */
    @Resource
    private RoomAccessPolicy access;
    /** 记录变更。 */
    @Resource
    private RoomOperationLogService history;
    /** 房间设置。 */
    @Resource
    private RoomInfoMapper rooms;

    /** 修改麦位数量。 */
    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void updateSeatCount(RoomSessionCommand operator, Integer value) {
        if (!RoomSeatCount.supports(value)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "麦位数量不支持");
        }
        RoomInfoDO room = access.lockManagedRoom(operator);
        if (value.equals(room.getSeatCount())) {
            return;
        }
        rooms.updateSeatCount(room.getRoomNo(), value);
        history.recordField(room, operator.userId(), RoomOperationType.UPDATE_SEAT_COUNT,
                RoomInfoField.SEAT_COUNT, room.getSeatCount(), value);
        publisher.changed(room.getRoomNo(), RoomInfoField.SEAT_COUNT);
    }

    /** 修改上麦方式。 */
    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void updateSeatMode(RoomSessionCommand operator, String value) {
        if (!RoomSeatMode.FREE.matches(value) && !RoomSeatMode.QUEUE.matches(value)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "上麦方式不支持");
        }
        RoomInfoDO room = access.lockManagedRoom(operator);
        if (value.equals(room.getSeatMode())) {
            return;
        }
        rooms.updateSeatMode(room.getRoomNo(), value);
        history.recordField(room, operator.userId(), RoomOperationType.UPDATE_SEAT_MODE,
                RoomInfoField.SEAT_MODE, room.getSeatMode(), value);
        publisher.changed(room.getRoomNo(), RoomInfoField.SEAT_MODE);
    }

    /** 修改排麦方式。 */
    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void updateQueueMode(RoomSessionCommand operator, String value) {
        if (!RoomQueueMode.AUTO.matches(value) && !RoomQueueMode.MANUAL.matches(value)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "排麦方式不支持");
        }
        RoomInfoDO room = access.lockManagedRoom(operator);
        if (value.equals(room.getQueueMode())) {
            return;
        }
        rooms.updateQueueMode(room.getRoomNo(), value);
        history.recordField(room, operator.userId(), RoomOperationType.UPDATE_QUEUE_MODE,
                RoomInfoField.QUEUE_MODE, room.getQueueMode(), value);
        publisher.changed(room.getRoomNo(), RoomInfoField.QUEUE_MODE);
    }
}
