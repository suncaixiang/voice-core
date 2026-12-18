package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomAccessType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * 按房间和版本隔离四位密码，只有校验结论进入会话脚本。
 *
 * @author scx
 */
@Component
class RoomPasswords {
    /** 独立于数据库保存的服务端密钥，所有 App 实例共用。 */
    @Value("${voice.room.password-key:${VOICE_ROOM_PASSWORD_KEY:}}")
    private String secret;

    /** 仅保护短数字口令，摘要绑定不可复用的房间号和本次授权版本。 */
    String hash(String roomNo, long version, String password) {
        if (password == null || !password.matches("[0-9]{4}")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "房间密码须为4位数字");
        }
        // 缺少部署密钥时禁止设置和校验，不能退化为无密钥摘要。
        if (secret.isBlank() || secret.length() < 32) {
            throw new BizException(ErrorCode.ROOM_UNAVAILABLE);
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String input = roomNo + ":" + version + ":" + password;
            return Base64.getEncoder().encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new BizException(ErrorCode.ROOM_UNAVAILABLE, "房间密码服务不可用", ex);
        }
    }

    /** 返回带版本的校验结论，脚本对比快照版本后才能放行或累计错误。 */
    String verify(RoomInfoDO room, String password) {
        if (room == null || !RoomAccessType.PASSWORD.matches(room.getAccessType())) {
            return "";
        }
        if (room.getPasswordHash() == null) {
            throw new BizException(ErrorCode.ROOM_UNAVAILABLE);
        }
        String actual = hash(room.getRoomNo(), room.getPasswordVersion(), password);
        boolean passed = MessageDigest.isEqual(actual.getBytes(StandardCharsets.US_ASCII),
                room.getPasswordHash().getBytes(StandardCharsets.US_ASCII));
        return (passed ? "pass:" : "fail:") + room.getPasswordVersion();
    }
}
