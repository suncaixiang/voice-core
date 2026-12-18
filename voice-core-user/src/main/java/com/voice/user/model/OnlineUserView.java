package com.voice.user.model;

/**
 * 全站在线用户的公开资料。只传周岁和已生效的图片键，不包含生日及连接信息。
 *
 * @author scx
 */
public record OnlineUserView(
        /** 8 位用户号。 */
        String userId,
        /** 昵称。 */
        String nickname,
        /** 已公开头像对象键。 */
        String avatarKey,
        /** 性别，未设置为空。 */
        String gender,
        /** 按 UTC+3 当天计算的周岁。 */
        Integer age,
        /** 账号所属国家二位代码。 */
        String countryCode,
        /** 启用国家的国旗对象键。 */
        String countryFlagKey,
        /** 当前登录人是否应看到关注按钮。 */
        boolean followable) {
}
