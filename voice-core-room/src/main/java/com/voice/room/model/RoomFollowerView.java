package com.voice.room.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 房间关注人名单上的一个人。地址由客户端 Facade 补。
 *
 * @author scx
 */
@Data
public class RoomFollowerView {
    /** 关注边主键。拼下一页游标用。 */
    private Long followId;
    /** 关注人 8 位用户号。 */
    private String userId;
    /** 昵称。 */
    private String nickname;
    /** 已公开头像对象键。 */
    private String avatarKey;
    /** 关注时间。 */
    private LocalDateTime followedAt;
}
