package com.voice.room.service.impl;

import com.voice.common.text.AppClock;
import com.voice.common.transaction.AfterCommit;
import com.voice.room.dao.RoomEventTaskMapper;
import com.voice.room.dataobject.RoomEventTaskDO;
import com.voice.room.enums.RoomEventType;
import com.voice.room.enums.RoomInfoField;
import com.voice.room.enums.RoomRole;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * 在业务事务中登记房间通知任务，提交后只向工作线程传递编号。
 *
 * @author scx
 */
@Service
class RoomEventPublisher {
    /** 即时和补偿共用的投递流程。 */
    @Resource
    private RoomEventDelivery delivery;
    /** 投递日志仅含任务编号和异常类型。 */
    private static final Logger LOG = LoggerFactory.getLogger(RoomEventPublisher.class);

    /** 业务事务中的独立投递任务。 */
    @Resource
    private RoomEventTaskMapper tasks;

    /** 业务提交线程不等待查询和发布。 */
    @Resource(name = "roomEventWorker")
    private TaskExecutor worker;

    /** 事务只写字段名。异步失败时保留任务，交给定时补偿。 */
    void changed(String roomNo, RoomInfoField... fields) {
        var task = new RoomEventTaskDO();
        task.setRoomNo(roomNo);
        task.setEventType(RoomEventType.ROOM_INFO_CHANGED.name());
        task.setChangedFields(Arrays.stream(fields).map(RoomInfoField::getField).collect(Collectors.joining(",")));
        enqueue(task);
    }

    /** 角色和目标用户同事务入库，变更方向由服务端决定。 */
    void roleChanged(String room, String user, RoomRole role) {
        var task = new RoomEventTaskDO();
        task.setRoomNo(room);
        task.setUserId(user);
        task.setEventType(RoomEventType.forRole(role).name());
        enqueue(task);
    }

    /** 即时任务仅传编号，排队期间不占租约。 */
    private void enqueue(RoomEventTaskDO task) {
        task.setRetryAt(AppClock.now().withNano(0));
        tasks.insert(task);
        long id = task.getId();
        AfterCommit.recoverable(() -> worker.execute(() -> delivery.publish(id)),
                ex -> LOG.warn("房间通知入队失败 id={} type={}", id, ex.getClass().getSimpleName()));
    }
}
