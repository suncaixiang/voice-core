package com.voice.user.service;

import com.voice.user.bo.LoginResultBO;
import com.voice.user.dto.ClientStamp;
import com.voice.user.model.command.LoginCommand;
import com.voice.user.model.dto.RefreshResult;
import com.voice.user.dataobject.UserAccountDO;

/**
 * 登录、刷新凭证、退出和注销。
 *
 * @author scx
 */
public interface LoginService {
    /** 返回当前设备是否有三方登录或转正记录，供登录页决定是否展示游客入口。 */
    boolean hasThirdPartyLogin(String deviceId);

    /**
     * 登录。没有可登录的账号时在这里注册。
     *
     * @param command 登录方式和身份令牌
     * @param client 设备号用于识别登录设备，版本、平台和语言用于会话信息
     * @param ip 客户端 IP
     * @return 新凭证和账号
     */
    LoginResultBO login(LoginCommand command, ClientStamp client, String ip);

    /**
     * 用 Refresh Token 轮换一对新凭证。不重新登录，也不延长会话。
     *
     * @param refreshToken 刷新凭证
     * @return 新的 Access Token 和 Refresh Token
     */
    RefreshResult refresh(String refreshToken);

    /**
     * 退出当前登录。凭证立即失效，账号保留。
     *
     * @param account 当前账号
     * @param sessionId 本次认证的登录编号
     */
    void logout(UserAccountDO account, String sessionId);

    /**
     * 注销当前账号，并让 Redis 里的登录会话立即失效。
     *
     * @param account 当前账号
     */
    void cancel(UserAccountDO account);
}
