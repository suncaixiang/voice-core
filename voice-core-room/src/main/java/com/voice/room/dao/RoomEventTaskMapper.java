package com.voice.room.dao;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;
import java.time.LocalDateTime;
import java.util.List;
import com.voice.room.dataobject.RoomEventTaskDO;
import com.voice.room.enums.RoomEventType;

/**
 * 房间投递任务，成功删除，异常按时间重试。
 *
 * @author scx
 */
@Mapper
public interface RoomEventTaskMapper {
    /** 与业务事务一起提交，只有已提交的任务能被领取。 */
    @Insert("INSERT INTO room_event_task(room_no,event_type,changed_fields,user_id,session_digest,former_admin,retry_at)"
            + " VALUES(#{roomNo},#{eventType},#{changedFields},#{userId},#{sessionDigest},#{formerAdmin},#{retryAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    void insert(RoomEventTaskDO task);

    /** 先按到期时间选取有限批次，避免全表加载。 */
    @Select("SELECT * FROM room_event_task WHERE retry_at<=#{now} ORDER BY retry_at,id LIMIT 50")
    List<RoomEventTaskDO> due(LocalDateTime now);

    /** 只允许一个实例领取当期任务，实例异常后租期结束自动可重试。 */
    @Update("UPDATE room_event_task SET retry_at=#{until} WHERE id=#{id} AND retry_at<=#{now}")
    int claim(@Param("id") long id, @Param("now") LocalDateTime now, @Param("until") LocalDateTime until);

    /** 旧即时线程不能再使用入队时的任务对象。 */
    @Select("SELECT * FROM room_event_task WHERE id=#{id} AND retry_at=#{until}")
    RoomEventTaskDO owned(@Param("id") long id, @Param("until") LocalDateTime until);

    /** 只结束本轮租约，不删除超时后被其他实例重新领取的任务。 */
    @Delete("DELETE FROM room_event_task WHERE id=#{id} AND retry_at=#{until}")
    int completeOwned(@Param("id") long id, @Param("until") LocalDateTime until);

    /** 按房间、账号及事件类型查询该用户尚未完成的任务。 */
    @Select("SELECT * FROM room_event_task WHERE room_no=#{room} AND user_id=#{user} AND event_type=#{type}")
    List<RoomEventTaskDO> listByUserAndType(@Param("room") String room, @Param("user") String user,
                                            @Param("type") RoomEventType type);

    /** 只清理已执行的任务，重复清理不影响其他事件。 */
    @Delete("DELETE FROM room_event_task WHERE id=#{id} AND event_type=#{type}")
    void complete(@Param("id") long id, @Param("type") RoomEventType type);
}
