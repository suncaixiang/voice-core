package com.voice.room.dataobject;

import lombok.Data;
import java.time.LocalDateTime;

/**
 * 可重试的房间通知或原会话清理任务，执行完成后删除。
 *
 * @author scx
 */
@Data
public class RoomEventTaskDO {
    /** 主键。 */
    private Long id;
    /** 房间号。 */
    private String roomNo;
    /** 待投递的房间事件。 */
    private String eventType;
    /** 逗号分隔的公开变更字段。 */
    private String changedFields;
    /** 管理员变更或强制退房的目标用户号，资料任务为空。 */
    private String userId;
    /** 原房间会话的摘要，不保存会话凭证。 */
    private String sessionDigest;
    /** 兼容原有退房任务的撤权通知，新任务按独立角色事件投递。 */
    private boolean formerAdmin;
    /** 下一次可领取的时间，领取后同时标识本轮租约。 */
    private LocalDateTime retryAt;
    /** 创建时间。 */
    private LocalDateTime created;
    /** 更新时间。 */
    private LocalDateTime modified;
}
