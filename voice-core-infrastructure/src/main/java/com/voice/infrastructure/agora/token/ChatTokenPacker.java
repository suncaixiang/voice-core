package com.voice.infrastructure.agora.token;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.TreeMap;
import java.util.zip.Deflater;

/**
 * 按声网 AccessToken2 签发 Chat 应用、用户凭证及 RTC 听众凭证。
 *
 * @author scx
 */
public final class ChatTokenPacker {
    /** Token 版本前缀。 */
    private static final String VERSION = "007";
    /** Chat 服务类型。 */
    private static final short SERVICE_CHAT = 5;
    /** User Token 权限。 */
    private static final short PRIVILEGE_USER = 1;
    /** App Token 权限。 */
    private static final short PRIVILEGE_APP = 2;
    /** Token salt。 */
    private static final SecureRandom RANDOM = new SecureRandom();

    private ChatTokenPacker() {
    }

    /**
     * 签给 Chat SDK 的 User Token。userId 是声网 username。
     */
    public static String userToken(String appId, String appCertificate, String userId, int expireSeconds) {
        // 没有 username 时不能把 null 写进载荷，空账号由声网拒绝。
        return build(appId, appCertificate, expireSeconds, userId == null ? "" : userId, PRIVILEGE_USER, null);
    }

    /**
     * 调 Chat REST 用的 App Token。不发给客户端。
     */
    public static String appToken(String appId, String appCertificate, int expireSeconds) {
        return build(appId, appCertificate, expireSeconds, "", PRIVILEGE_APP, null);
    }

    /** RTC 只授予加入频道权限。 */
    public static String audience(String appId, String certificate, String channel, String account, int ttl) {
        return build(appId, certificate, ttl, account, (short) 1, channel);
    }

    private static String build(String appId, String appCertificate, int expireSeconds, String userId, short privilege, String channel) {
        // AppId 和证书必须是 32 位十六进制，过期时间必须为正，否则签出来声网不会认。
        if (!hex32(appId) || !hex32(appCertificate) || expireSeconds <= 0) {
            throw new IllegalArgumentException("声网 Token 配置不正确");
        }
        int issueTs = (int) (System.currentTimeMillis() / 1000);
        int salt = RANDOM.nextInt();
        try {
            ChatByteBuf payload = new ChatByteBuf()
                    .putString(appId)
                    .putInt(issueTs)
                    .putInt(expireSeconds)
                    .putInt(salt)
                    .putShort((short) 1);
            writeService(payload, privilege, expireSeconds, channel, userId);
            byte[] signing = sign(appCertificate, issueTs, salt);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signing, "HmacSHA256"));
            byte[] signature = mac.doFinal(payload.asBytes());
            ChatByteBuf packed = new ChatByteBuf();
            // Token007 的签名要带 2 字节长度。直接拼接 HMAC 时声网会当成坏 Token。
            packed.putBytes(signature);
            packed.copy(payload.asBytes());
            return VERSION + Base64.getEncoder().encodeToString(compress(packed.asBytes()));
        } catch (IllegalArgumentException ex) {
            // 参数错误原样抛出，不能包成签发失败，否则配置问题和算法异常分不清。
            throw ex;
        } catch (Exception ex) {
            // 加密或压缩失败没有可用 Token，不能返回半截字符串。
            throw new IllegalStateException("声网 Token 签发失败", ex);
        }
    }

    /** 声网 Chat 只写账号，RTC 在账号前还要写频道。 */
    private static void writeService(ChatByteBuf payload, short privilege, int expireSeconds, String channel, String userId) {
        TreeMap<Short, Integer> privileges = new TreeMap<>();
        privileges.put(privilege, expireSeconds);
        // 两种服务的二进制字段顺序不同，Chat 不写频道占位。
        if (channel == null) {
            payload.putShort(SERVICE_CHAT).putIntMap(privileges);
        } else {
            payload.putShort((short) 1).putIntMap(privileges).putString(channel);
        }
        payload.putString(userId);
    }

    private static byte[] sign(String appCertificate, int issueTs, int salt) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(new ChatByteBuf().putInt(issueTs).asBytes(), "HmacSHA256"));
        byte[] first = mac.doFinal(appCertificate.getBytes(StandardCharsets.UTF_8));
        mac.init(new SecretKeySpec(new ChatByteBuf().putInt(salt).asBytes(), "HmacSHA256"));
        return mac.doFinal(first);
    }

    private static byte[] compress(byte[] data) {
        Deflater deflater = new Deflater();
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        try {
            deflater.setInput(data);
            deflater.finish();
            byte[] buf = new byte[Math.max(64, data.length)];
            // zlib 一次不一定吐完，没结束就继续写，否则 Base64 里是截断的载荷。
            while (!deflater.finished()) {
                int n = deflater.deflate(buf);
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    private static boolean hex32(String value) {
        return value != null && value.length() == 32 && value.chars().allMatch(ChatTokenPacker::hex);
    }

    private static boolean hex(int ch) {
        return (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F');
    }
}
