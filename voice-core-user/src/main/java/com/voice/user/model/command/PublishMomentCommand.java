package com.voice.user.model.command;

import lombok.Data;

import java.util.List;

/**
 * 发布一条动态。正文和图片不能都空。
 *
 * @author scx
 */
@Data
public class PublishMomentCommand {
    /** 作者 8 位用户号。 */
    private String userId;
    /** 正文。可空。 */
    private String content;
    /** 动态图对象键，最多 9 张。 */
    private List<String> objectKeys;
}
