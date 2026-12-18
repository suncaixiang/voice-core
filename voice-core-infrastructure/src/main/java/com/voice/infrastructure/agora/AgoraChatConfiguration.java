package com.voice.infrastructure.agora;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Agora Chat 客户端。缺配置时不访问声网，签发凭证会明确失败。
 *
 * @author scx
 */
@Configuration
@EnableConfigurationProperties(AgoraChatProperties.class)
public class AgoraChatConfiguration {
    /** 启动时只打 host，不打证书。 */
    private static final Logger LOG = LoggerFactory.getLogger(AgoraChatConfiguration.class);

    /**
     * 配置齐了才创建 REST 客户端。
     */
    @Bean
    public AgoraChatClient agoraChatClient(AgoraChatProperties properties, ObjectMapper json) {
        // 缺 AppId、证书或域名时不连声网。签发会明确失败，而不是启动时报错。
        if (!properties.ready()) {
            LOG.warn("声网 Chat 配置不齐，即时通讯接口会返回不可用");
            return new DisabledAgoraChatClient();
        }
        LOG.info("声网 Chat 客户端已创建 host={}", properties.getRestHost());
        return new AgoraChatRestClient(properties, json);
    }
}
