package com.voice.infrastructure.contentsecurity;

import com.aliyun.credentials.models.Config;
import com.aliyun.green20220302.Client;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 图片审核客户端只创建一次。未启用时不访问元数据服务，调用审核会明确失败。
 *
 * @author scx
 */
@Configuration
@EnableConfigurationProperties(ContentSecurityProperties.class)
public class ContentSecurityConfiguration {
    private static final Logger log = LoggerFactory.getLogger(ContentSecurityConfiguration.class);

    /**
     * 使用 ECS RAM 角色和 IMDSv2。角色或 Endpoint 缺失时进程不能启动，避免带着无效审核配置上线。
     */
    @Bean
    @ConditionalOnProperty(prefix = "voice.content-security", name = "enabled", havingValue = "true")
    public Client contentSecurityClient(ContentSecurityProperties properties) throws Exception {
        // 没配时按空串判断，不能对 null 调 strip。
        String roleName = properties.getRoleName() == null ? "" : properties.getRoleName().strip();
        String endpoint = properties.getEndpoint() == null ? "" : properties.getEndpoint().strip();
        // 角色或 Endpoint 缺一截就不要创建客户端，避免带着无效审核配置去访问元数据。
        if (roleName.isEmpty() || endpoint.isEmpty()) {
            throw new IllegalStateException("内容安全配置不可用：未配置 ECS RAM 角色或 Endpoint");
        }
        Config credential = new Config();
        credential.setType("ecs_ram_role");
        credential.setRoleName(roleName);
        credential.setDisableIMDSv1(properties.isDisableImdsV1());
        com.aliyun.teaopenapi.models.Config config = new com.aliyun.teaopenapi.models.Config();
        config.setCredential(new com.aliyun.credentials.Client(credential));
        config.setRegionId(properties.getRegion());
        config.setEndpoint(endpoint);
        config.setConnectTimeout(properties.getConnectTimeoutMillis());
        config.setReadTimeout(properties.getReadTimeoutMillis());
        log.info("内容安全客户端已创建 region={} endpoint={} imdsV2={}", properties.getRegion(), endpoint, properties.isDisableImdsV1());
        return new Client(config);
    }

    /**
     * 审核入口。没有客户端时，审核结果为不可用，不会自动通过。
     */
    @Bean
    public ContentSecurityService contentSecurityService(ContentSecurityProperties properties, ObjectMapper json,
                                                         ObjectProvider<Client> clients) {
        Client client = clients.getIfAvailable();
        // 没启用时不访问元数据。审核入口仍要在，结果是不可用，不能自动通过。
        if (client == null) {
            log.warn("内容安全配置不可用，图片审核不会自动通过");
            return new AliyunContentSecurityService(json, null, properties.getService());
        }
        return new AliyunContentSecurityService(json, client::imageModeration, properties.getService());
    }
}
