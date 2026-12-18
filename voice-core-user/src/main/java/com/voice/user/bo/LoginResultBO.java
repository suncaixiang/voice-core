package com.voice.user.bo;

import com.voice.user.dataobject.UserAccountDO;

/**
 * 一次登录签发的凭证和账号。
 *
 * @author scx
 */
public record LoginResultBO(
        /** 访问凭证。 */
        String accessToken,
        /** 刷新凭证。 */
        String refreshToken,
        /** Access Token 剩余秒数。 */
        long expiresIn,
        /** 登录会话剩余秒数。 */
        long refreshExpiresIn,
        /** 登录会话到期时间，Unix 毫秒。 */
        long expireAt,
        /** 当前账号。 */
        UserAccountDO account,
        /** 按本次登录 IP 判定的国家代码。只用于预填，不写入账号。 */
        String suggestedCountryCode
) {
}
