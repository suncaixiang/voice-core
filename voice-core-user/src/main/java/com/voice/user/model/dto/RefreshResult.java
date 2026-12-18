package com.voice.user.model.dto;

/**
 * 刷新后的一对新凭证。接口层再补上固定的 Bearer。
 *
 * @author scx
 */
public record RefreshResult(
        /** 新的访问凭证。 */
        String accessToken,
        /** 新的刷新凭证。 */
        String refreshToken,
        /** Access Token 剩余秒数。 */
        long expiresIn,
        /** 登录会话剩余秒数。 */
        long refreshExpiresIn
) {
}
