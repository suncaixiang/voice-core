package com.voice.infrastructure.agora;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 声网 Agora Chat。测试和正式环境各自配置，证书不写进仓库。
 *
 * @author scx
 */
@Data
@ConfigurationProperties(prefix = "voice.agora.chat")
public class AgoraChatProperties {
    /** 声网项目 App ID。32 位十六进制。 */
    private String appId = "";
    /** 声网 App Certificate。日志不打印。 */
    private String appCertificate = "";
    /** REST 域名，不含协议，例如 a41.chat.agora.io。 */
    private String restHost = "";
    /** 签给 SDK 的 User Token 有效期。 */
    private Duration userTokenTtl = Duration.ofHours(24);
    /** 调 REST 用的 App Token 有效期。 */
    private Duration appTokenTtl = Duration.ofHours(24);
    /** 连接超时，毫秒。 */
    private int connectTimeoutMillis = 3000;
    /** 读取超时，毫秒。读取超时不重试。 */
    private int readTimeoutMillis = 6000;

    /**
     * App ID、证书、域名都齐了才能调声网。
     */
    public boolean ready() {
        return notBlank(appId) && notBlank(appCertificate) && notBlank(restHost);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
