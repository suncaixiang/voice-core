package com.voice.room.dataobject;

import lombok.Data;
import java.time.LocalDateTime;

/**
 * 房间操作记录。
 *
 * @author scx
 */
@Data
public class RoomOperationLogDO {
    /** 主键。 */
    private Long id;
    /** 房间号。 */
    private String roomNo;
    /** 操作来源。 */
    private String operatorType;
    /** 操作用户号。 */
    private String operatorUserId;
    /** 后台账号主键。 */
    private Long operatorAdminId;
    /** 操作时的角色。 */
    private String operatorRole;
    /** 操作类型。 */
    private String operationType;
    /** 修改前数据。 */
    private String beforeData;
    /** 修改后数据。 */
    private String afterData;
    /** 创建时间。 */
    private LocalDateTime created;
    /** 更新时间。 */
    private LocalDateTime modified;
}
