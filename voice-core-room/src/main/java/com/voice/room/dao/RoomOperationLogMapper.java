package com.voice.room.dao;

import com.voice.room.dataobject.RoomOperationLogDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;

/**
 * 只追加房间操作审计记录。
 *
 * @author scx
 */
@Mapper
public interface RoomOperationLogMapper {
    /** 与房间业务共用事务，记录实际操作人的身份与变化。 */
    @Insert("INSERT INTO room_operation_log(room_no,operator_type,operator_user_id,operator_admin_id,operator_role,"
            + "operation_type,before_data,after_data) VALUES(#{roomNo},#{operatorType},"
            + "#{operatorUserId},#{operatorAdminId},#{operatorRole},#{operationType},#{beforeData},#{afterData})")
    void insert(RoomOperationLogDO row);
}
