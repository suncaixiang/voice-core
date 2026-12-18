package com.voice.infrastructure.media;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AWS S3。默认关闭。测试和开发环境单独打开，生产使用环境变量。
 *
 * @author scx
 */
@Data
@ConfigurationProperties(prefix = "voice.storage.s3")
public class MediaStorageProperties {
    /** 关闭时上传和存在判断直接失败，不当作对象已存在。 */
    private boolean enabled;
    /** 区域，例如 eu-central-1。 */
    private String region = "eu-central-1";
    /** 桶名。 */
    private String bucket = "";
    /** 访问密钥编号。只从配置读取，不写进代码。 */
    private String accessKeyId = "";
    /** 访问密钥。日志不打印。 */
    private String secretAccessKey = "";
    /** 媒体文件的 CloudFront 根地址，必须是 https。 */
    private String cloudfrontDomain = "";
}
