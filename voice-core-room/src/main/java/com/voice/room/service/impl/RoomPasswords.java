package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomAccessType;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * 按房间隔离四位密码，只有校验结论进入会话脚本。
 *
 * @author scx
 */
@Component
class RoomPasswords {
    /** 所有 App 实例共用的 HMAC 密钥。进程重启不得更换，否则已设密码无法校验。 */
    @SuppressWarnings("PMD.HardCodedCryptoKey")
    private static final String SECRET = "02524afed5555950e38c7922f63befec1fd2932688cf3385b98528337f0aa5c8";

    /** 仅保护短数字口令，摘要绑定不可复用的房间号。 */
    String hash(String roomNo, String password) {
        // 入口已约束四位数字时仍复核，避免摘要输入漂移。
        if (password == null || !password.matches("[0-9]{4}")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "房间密码须为4位数字");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String input = roomNo + ":" + password;
            return Base64.getEncoder().encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new BizException(ErrorCode.ROOM_UNAVAILABLE, "房间密码服务不可用", ex);
        }
    }

    /** 仅返回本次申请的验密结果，供进房脚本处理放行与错误计数。 */
    String verify(RoomInfoDO room, String password) {
        if (room == null || !RoomAccessType.PASSWORD.matches(room.getAccessType())) {
            return "";
        }
        if (room.getPasswordHash() == null) {
            throw new BizException(ErrorCode.ROOM_UNAVAILABLE);
        }
        String actual = hash(room.getRoomNo(), password);
        boolean passed = MessageDigest.isEqual(actual.getBytes(StandardCharsets.US_ASCII),
                room.getPasswordHash().getBytes(StandardCharsets.US_ASCII));
        return passed ? "pass" : "fail";
    }
}
