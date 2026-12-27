package com.voice.user.model.command;

import com.voice.user.dto.ClientStamp;
import com.voice.user.enums.LoginMethod;

/**
 * 游客使用第三方授权转正，操作人和设备信息由服务端绑定。
 *
 * @author scx
 */
public record GuestUpgradeCommand(
        /** 当前游客的用户号。 */
        String userId,
        /** 发起转正的登录编号，用于复核和退出本次登录关联的房间。 */
        String loginSessionId,
        /** 正式注册平台。 */
        LoginMethod method,
        /** 待服务端验证的三方凭证。 */
        String identityToken,
        /** 本次授权的客户端信息，来自公共请求头。 */
        ClientStamp client,
        /** 本次注册 IP。 */
        String ip) {

    /** 授权凭证、登录编号和设备信息不得出现在日志中。 */
    @Override
    public String toString() {
        return "GuestUpgradeCommand[userId=" + userId + ", method=" + method + "]";
    }
}
