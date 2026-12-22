package com.voice.room.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.room.dao.RoomEventTaskMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomEventTaskDO;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomEventType;
import com.voice.room.enums.RoomInfoField;
import com.voice.room.enums.RoomRole;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.core.task.TaskExecutor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.util.ReflectionTestUtils.setField;

/**
 * 房间事件的存储编码、公开字段白名单和未知任务兼容性。
 *
 * @author scx
 */
class RoomEventPublisherTest {
    /** 用旧版协议名验证每个字段，原图键和密码不能进入公开字段表。 */
    @Test
    void publicFieldNamesRoundTrip() {
        for (RoomInfoField field : RoomInfoField.values()) {
            // 保留独立的协议对照，新增字段必须在编译测试时显式确认对外名称。
            String name = switch (field) {
                case ROOM_NAME -> "roomName";
                case INTRODUCTION -> "introduction";
                case ANNOUNCEMENT -> "announcement";
                case COVER_URL -> "coverUrl";
                case BACKGROUND_KEY -> "backgroundKey";
                case BACKGROUND_URL -> "backgroundUrl";
                case COUNTRY_CODE -> "countryCode";
                case SEAT_COUNT -> "seatCount";
                case SEAT_MODE -> "seatMode";
                case QUEUE_MODE -> "queueMode";
                case ACCESS_TYPE -> "accessType";
            };
            assertEquals(name, field.getField());
            assertEquals(field, RoomInfoField.fromField(name));
        }
        assertThrows(IllegalArgumentException.class, () -> RoomInfoField.fromField("coverKey"));
        assertThrows(IllegalArgumentException.class, () -> RoomInfoField.fromField("passwordHash"));
    }

    /** 多字段顺序由发布方决定，角色变化沿用历史任务编码。 */
    @Test
    void persistsExistingEventCodesAndFieldOrder() {
        var publisher = new RoomEventPublisher();
        var tasks = mock(RoomEventTaskMapper.class);
        setField(publisher, "tasks", tasks);
        setField(publisher, "worker", mock(TaskExecutor.class));
        doAnswer(call -> {
            call.getArgument(0, RoomEventTaskDO.class).setId(1L);
            return null;
        }).when(tasks).insert(any());
        publisher.changed("0123456", RoomInfoField.SEAT_COUNT, RoomInfoField.ANNOUNCEMENT);
        publisher.roleChanged("0123456", "01234567", RoomRole.ADMIN);
        publisher.roleChanged("0123456", "01234567", RoomRole.MEMBER);
        var capture = ArgumentCaptor.forClass(RoomEventTaskDO.class);
        verify(tasks, times(3)).insert(capture.capture());
        var stored = capture.getAllValues();
        assertEquals("seatCount,announcement", stored.getFirst().getChangedFields());
        assertEquals(List.of("ROOM_INFO_CHANGED", "ROOM_ADMIN_ADDED", "ROOM_ADMIN_REMOVED"),
                stored.stream().map(RoomEventTaskDO::getEventType).toList());
    }

    /** 旧节点不认识的任务和包含非公开字段的任务都不得误发或标记完成。 */
    @Test
    void retainsUnknownTasksWithoutPartialDelivery() {
        var delivery = new RoomEventDelivery();
        var tasks = mock(RoomEventTaskMapper.class);
        var rooms = mock(RoomInfoMapper.class);
        var redis = mock(RedissonClient.class);
        var lock = mock(RLock.class);
        setField(delivery, "rooms", rooms);
        setField(delivery, "redis", redis);
        setField(delivery, "tasks", tasks);
        setField(delivery, "json", new ObjectMapper());
        var row = new RoomInfoDO();
        row.setStatus("ACTIVE");
        var task = new RoomEventTaskDO();
        task.setRoomNo("0123456");
        task.setId(8L);
        when(rooms.getByRoomNo(task.getRoomNo())).thenReturn(row);
        when(redis.getLock(anyString())).thenReturn(lock);
        when(lock.tryLock()).thenReturn(true);
        when(tasks.claim(anyLong(), any(), any())).thenReturn(1);
        when(tasks.owned(anyLong(), any())).thenReturn(task);
        task.setEventType("ROOM_FUTURE_EVENT");
        delivery.publish(8L);
        task.setEventType(RoomEventType.ROOM_INFO_CHANGED.name());
        task.setChangedFields("announcement,coverKey");
        delivery.publish(8L);
        verify(rooms, times(2)).getByRoomNo(task.getRoomNo());
        verify(redis, never()).getScript();
        verify(tasks, never()).completeOwned(anyLong(), any());
    }
}
