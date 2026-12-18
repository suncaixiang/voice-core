package com.voice.user.model.command;

import lombok.Data;

/**
 * 发表评论或回复。
 *
 * @author scx
 */
@Data
public class CreateMomentCommentCommand {
    /** 评论人 8 位用户号。 */
    private String userId;
    /** 动态主键。 */
    private long momentId;
    /** 评论正文。 */
    private String content;
    /** 用户点到的评论主键。一级评论为空。服务端会改成挂在一级评论上。 */
    private Long parentId;
}
