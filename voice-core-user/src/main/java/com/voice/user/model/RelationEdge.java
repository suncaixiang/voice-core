package com.voice.user.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 关注边上的两端和写入时间。批量关系查询用。
 *
 * @author scx
 */
@Data
public class RelationEdge {
    /** 关注人 8 位用户号。 */
    private String followerId;
    /** 被关注人 8 位用户号。 */
    private String followingId;
    /** 关注时间。 */
    private LocalDateTime created;
    /** 关注主键。 */
    private Long id;
}
