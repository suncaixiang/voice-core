package com.voice.infrastructure.media;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * S3 客户端只创建一次。未打开时不创建客户端，调用存储会提示配置不可用。
 *
 * @author scx
 */
@Configuration
@EnableConfigurationProperties(MediaStorageProperties.class)
public class MediaStorageConfiguration {
    /**
     * 同步 S3 客户端。
     *
     * @param properties 存储配置
     * @return 单例客户端
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "voice.storage.s3", name = "enabled", havingValue = "true")
    public S3Client mediaS3Client(MediaStorageProperties properties) {
        require(properties);
        return S3Client.builder()
                .region(Region.of(properties.getRegion().strip()))
                .credentialsProvider(credentials(properties))
                .httpClient(UrlConnectionHttpClient.create())
                .build();
    }

    /**
     * 存储服务。客户端不存在时仍注册，避免调用方缺少 Bean。
     *
     * @param clients    S3 客户端
     * @param properties 存储配置
     * @return 存储服务
     */
    @Bean
    public MediaStorageService mediaStorageService(ObjectProvider<S3Client> clients,
                                                   MediaStorageProperties properties) {
        S3Client client = clients.getIfAvailable();
        // 未启用存储时仅保留 URL 转换，上传时再提示配置不可用。
        ObjectStore store = client == null ? null : new S3ObjectStore(client, properties);
        return new S3MediaStorageService(store, properties);
    }

    private static StaticCredentialsProvider credentials(MediaStorageProperties properties) {
        return StaticCredentialsProvider.create(AwsBasicCredentials.create(
                properties.getAccessKeyId().strip(), properties.getSecretAccessKey().strip()));
    }

    private static void require(MediaStorageProperties properties) {
        // 区域、桶、凭证或 https 域名缺一截就不要创建客户端，避免写入后无法生成展示地址。
        if (blank(properties.getRegion()) || blank(properties.getBucket())
                || blank(properties.getAccessKeyId()) || blank(properties.getSecretAccessKey())
                || blank(properties.getCloudfrontDomain())
                || !properties.getCloudfrontDomain().strip().startsWith("https://")) {
            throw new IllegalStateException("对象存储配置不可用：未配置 AWS S3 或 CloudFront");
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
