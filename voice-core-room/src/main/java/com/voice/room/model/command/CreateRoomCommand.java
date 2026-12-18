package com.voice.room.model.command;

import lombok.Data;

/**
 * 创建房间。
 *
 * @author scx
 */
@Data
public class CreateRoomCommand {
    /** 房主 8 位用户号。 */
    private String ownerUserId;
    /** 房间名称。 */
    private String roomName;
    /** 封面对象键。客户端必填，后台代建可空。 */
    private String coverKey;
    /** 背景图对象键。可空，必须是启用中的图库。 */
    private String backgroundKey;
    /** 简介。可空。 */
    private String introduction;
    /** 后台代建时为 true。不拦曾经建过的房间，只拦未解散的。 */
    private boolean adminCreate;
}
