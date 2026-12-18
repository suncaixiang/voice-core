package com.voice.user.model;

import com.voice.user.enums.UserRelationStatus;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 关注、粉丝或好友名单上的一个人。地址和在线由客户端 Facade 补。
 *
 * @author scx
 */
@Data
public class RelationMember {
    /** 对方 8 位用户号。 */
    private String userId;
    /** 昵称。 */
    private String nickname;
    /** 已公开头像对象键。 */
    private String avatarKey;
    /** 登录者视角的关系。 */
    private UserRelationStatus relationStatus;
    /** 本条关系时间。好友取较晚的关注时间。 */
    private LocalDateTime relationCreatedAt;
}
