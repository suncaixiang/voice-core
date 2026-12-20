package com.voice.room.dataobject;

import lombok.Data;
import java.time.LocalDateTime;

/**
 * 房间黑名单。
 *
 * @author scx
 */
@Data
public class RoomBlacklistDO {
    /** 主键。 */
    private Long id;
    /** 房间号。 */
    private String roomNo;
    /** 被拉黑用户号。 */
    private String userId;
    /** 操作用户号。 */
    private String operatorUserId;
    /** 创建时间。 */
    private LocalDateTime created;
    /** 更新时间。 */
    private LocalDateTime modified;
}
