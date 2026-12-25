package com.voice.user.model;

/**
 * 第三方登录时读到或新建的身份归属。绑定主键可区分同一用户解绑后重新绑定的记录。
 *
 * @author scx
 */
public record LoginIdentity(
        /** 绑定主键，仅用于签发前复核。 */
        long id,
        /** 该身份对应的 Voice 用户号。 */
        String userId) {
}
