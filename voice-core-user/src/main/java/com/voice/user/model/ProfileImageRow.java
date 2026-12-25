package com.voice.user.model;

import lombok.Data;

/**
 * 用户在一个图片场景最后提交的资源，仅用于本人查询。
 *
 * @author scx
 */
@Data
public class ProfileImageRow {
    /** 头像或个人背景。 */
    private String scene;
    /** 最后提交的对象键。 */
    private String objectKey;
    /** 机审或人工已经生效的资源结论。 */
    private String resourceStatus;
}
