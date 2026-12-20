package com.voice.user.manager;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.security.TokenCodec;
import com.voice.infrastructure.config.VoiceProperties;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 封装刷新重试缓存的存量载荷格式，不处理登录会话和 Redis 操作。
 *
 * @author scx
 */
final class RefreshRetryCodec {
    /** 只记录异常类别和不可逆摘要前缀。 */
    private static final Logger LOG = LoggerFactory.getLogger(RefreshRetryCodec.class);
    /** 缓存载荷编码。 */
    private static final Base64.Encoder CIPHER_ENCODER = Base64.getUrlEncoder().withoutPadding();
    /** 原有缓存格式的解码器。 */
    private static final Base64.Decoder CIPHER_DECODER = Base64.getUrlDecoder();
    /** 与当前进程的签发服务共用安全随机源。 */
    private final SecureRandom random;
    /** 每次初始化时准备一次载荷保护密钥。 */
    private final byte[] cipherKey;

    /** 保持原有配置和进程内随机密钥的选择规则。 */
    RefreshRetryCodec(VoiceProperties properties, SecureRandom random) {
        this.random = random;
        this.cipherKey = deriveKey(properties);
    }

    /** 轮换时保护需要短期保留的重试结果。 */
    String encrypt(String accessToken, String refreshToken) {
        try {
            byte[] iv = new byte[12];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cipherKey, "AES"), new GCMParameterSpec(128, iv));
            byte[] body = cipher.doFinal((accessToken + "\n" + refreshToken).getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[iv.length + body.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(body, 0, packed, iv.length, body.length);
            return CIPHER_ENCODER.encodeToString(packed);
        } catch (java.security.GeneralSecurityException ex) {
            // 封不上重试载荷就无法做幂等刷新，按服务不可用，不把明文令牌落进 Redis。
            LOG.error("refresh retry payload cannot be sealed");
            throw new BizException(ErrorCode.AUTH_SERVICE_UNAVAILABLE, ErrorCode.AUTH_SERVICE_UNAVAILABLE.message(), ex);
        }
    }

    /** 重试仅解码原有结果，不再轮换。 */
    String[] decrypt(String cipherText) {
        try {
            byte[] packed = CIPHER_DECODER.decode(cipherText);
            // 密文至少要有 12 字节 IV，更短说明不是本服务封的。
            if (packed.length <= 12) {
                throw new IllegalArgumentException("short");
            }
            byte[] iv = new byte[12];
            System.arraycopy(packed, 0, iv, 0, 12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(cipherKey, "AES"), new GCMParameterSpec(128, iv));
            String plain = new String(cipher.doFinal(packed, 12, packed.length - 12), StandardCharsets.UTF_8);
            return parseTokens(plain);
        } catch (RuntimeException | java.security.GeneralSecurityException ex) {
            // 解不开就当这次刷新无效，不能把损坏的密文再签成新凭证。
            LOG.warn("refresh retry payload cannot be recovered");
            ErrorCode error = ErrorCode.REFRESH_TOKEN_INVALID_OR_EXPIRED;
            throw new BizException(error, error.message(), ex);
        }
    }

    /** 保持原有密钥来源，避免重构后已有重试记录失效。 */
    private byte[] deriveKey(VoiceProperties properties) {
        String secret = properties.getAuth().getJwtSecret();
        byte[] material;
        if (secret == null || secret.isBlank()) {
            // 没配密钥时用进程内随机数，重启后旧的重试密文自然解不开。
            material = new byte[32];
            random.nextBytes(material);
        } else {
            material = secret.getBytes(StandardCharsets.UTF_8);
        }
        try {
            return MessageDigest.getInstance("SHA-256").digest(material);
        } catch (java.security.NoSuchAlgorithmException ex) {
            // SHA-256 缺失是运行环境坏了，不能退化成明文密钥。
            throw new IllegalStateException(ex);
        }
    }

    /** 校验重试记录中的凭证格式。 */
    private static String[] parseTokens(String plain) {
        int splitAt = plain.indexOf('\n');
        // 明文必须是 Access 和 Refresh 两段，缺一段就不能当幂等结果返回。
        if (splitAt <= 0 || splitAt >= plain.length() - 1) {
            throw new IllegalArgumentException("shape");
        }
        String accessToken = plain.substring(0, splitAt);
        String refreshToken = plain.substring(splitAt + 1);
        // 解出来的串也要符合 Token 形态，防止把损坏的明文签出去。
        if (!TokenCodec.acceptable(accessToken) || !TokenCodec.acceptable(refreshToken)) {
            throw new IllegalArgumentException("token");
        }
        return new String[]{accessToken, refreshToken};
    }
}
