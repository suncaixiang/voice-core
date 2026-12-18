package com.voice.user.model.command;

/**
 * 登录写入参数。不是 HTTP 请求体。
 *
 * @author scx
 */
public record LoginCommand(
        /** 登录方式：FACEBOOK、GOOGLE、APPLE、GUEST。 */
        String method,
        /** 平台身份令牌。游客不使用。 */
        String identityToken
) {
}
