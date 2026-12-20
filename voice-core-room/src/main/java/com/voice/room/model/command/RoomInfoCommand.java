package com.voice.room.model.command;

import lombok.Data;

/**
 * 全量替换房间资料。
 *
 * @author scx
 */
@Data
public class RoomInfoCommand {
    /** 名称。 */
    private String roomName;
    /** 封面对象键。 */
    private String coverKey;
    /** 简介。 */
    private String introduction;
    /** 公告。 */
    private String announcement;
}
