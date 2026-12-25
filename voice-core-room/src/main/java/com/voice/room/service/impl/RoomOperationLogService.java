package com.voice.room.service.impl;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import com.voice.room.dao.RoomOperationLogMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.dataobject.RoomOperationLogDO;
import com.voice.room.enums.RoomInfoField;
import com.voice.room.enums.RoomOperatorType;
import com.voice.room.enums.RoomOperationType;
import com.voice.room.enums.RoomRole;
import com.voice.common.text.JsonUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.user.enums.MediaResourceStatus;
import java.util.Collections;
import java.util.Map;

/**
 * 记录房间变更，调用方的写事务负责提交。
 *
 * @author scx
 */
@Service
public class RoomOperationLogService {
    /** 操作历史。 */
    @Resource
    private RoomOperationLogMapper logs;
    /** 序列化允许记录的字段。 */
    @Resource
    private ObjectMapper json;

    /** 用户操作以锁内读到的房主身份为准，管理员角色已复核。 */
    void record(RoomInfoDO room, String user, RoomOperationType type, Object before, Object after) {
        var row = new RoomOperationLogDO();
        row.setOperatorType(RoomOperatorType.APP.name());
        row.setOperatorRole((room.getOwnerUserId().equals(user) ? RoomRole.OWNER : RoomRole.ADMIN).name());
        row.setOperatorUserId(user);
        save(row, room.getRoomNo(), type, before, after);
    }

    /** 单字段变更统一使用协议字段名，保留首次设置或清空时的空值。 */
    void recordField(RoomInfoDO room, String user, RoomOperationType type, RoomInfoField field,
                     Object before, Object after) {
        record(room, user, type, Collections.singletonMap(field.getField(), before),
                Collections.singletonMap(field.getField(), after));
    }

    /** 后台账号取自运营后台的认证上下文。 */
    void admin(String room, Long admin, RoomOperationType type, Object after) {
        var row = new RoomOperationLogDO();
        row.setOperatorType(RoomOperatorType.ADMIN.name());
        row.setOperatorAdminId(admin);
        save(row, room, type, null, after);
    }

    /** 自动解散和账号注销清理由系统执行，不占用后台账号。 */
    void system(String room, RoomOperationType type, Object after) {
        var row = new RoomOperationLogDO();
        row.setOperatorType(RoomOperatorType.SYSTEM.name());
        save(row, room, type, null, after);
    }

    /** 审核结论以人工审核账号或系统身份记账。 */
    void review(String room, MediaResourceStatus before, MediaResourceStatus after, Long reviewerId) {
        var row = new RoomOperationLogDO();
        row.setOperatorType(reviewerId == null ? RoomOperatorType.SYSTEM.name() : RoomOperatorType.ADMIN.name());
        row.setOperatorAdminId(reviewerId);
        save(row, room, RoomOperationType.COVER_REVIEW, Map.of("status", before.name()),
                Map.of("status", after.name()));
    }

    /** 只保存业务传入的差异，不序列化整条房间记录或会话。 */
    private void save(RoomOperationLogDO row, String room, RoomOperationType type, Object before, Object after) {
        row.setRoomNo(room);
        row.setOperationType(type.name());
        row.setBeforeData(before == null ? null : JsonUtils.write(json, before));
        row.setAfterData(after == null ? null : JsonUtils.write(json, after));
        logs.insert(row);
    }
}
