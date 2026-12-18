package com.voice.user.model.command;

/**
 * 完善资料的写入参数。不是 HTTP 请求体。
 *
 * @author scx
 */
public record CompleteProfileCommand(
        /** 昵称。先按原文判断长度，再替换屏蔽词。 */
        String nickname,
        /** 简介。不传保留，空串清掉。 */
        String introduction,
        /** 头像对象键。不传保留本人当前看到的图，空串清掉。 */
        String avatarKey,
        /** 背景图对象键。不传保留本人当前看到的图，空串清掉。 */
        String backgroundKey,
        /** 性别。 */
        String gender,
        /** 出生日期，格式 yyyy-MM-dd。 */
        String birthDate,
        /** 国家二位代码。不传保留原来的值。 */
        String countryCode
) {
}
