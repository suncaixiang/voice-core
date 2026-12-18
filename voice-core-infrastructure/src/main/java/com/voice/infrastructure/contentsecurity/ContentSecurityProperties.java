package com.voice.infrastructure.contentsecurity;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 阿里云图片审核。不保存 AccessKey。TEST 和 PROD 各自配置角色与 Endpoint。
 *
 * @author scx
 */
@ConfigurationProperties(prefix = "voice.content-security")
public class ContentSecurityProperties {
    /** 未启用时审核调用直接失败，不会自动通过。 */
    private boolean enabled = false;
    /** 区域，法兰克福为 eu-central-1。 */
    private String region = "eu-central-1";
    /** 内网 Endpoint。部署在法兰克福 VPC 时使用。 */
    private String endpoint = "green-cip-vpc.eu-central-1.aliyuncs.com";
    /** 图片审核服务。 */
    private String service = "postImageCheckByVL_global";
    /** ECS RAM 角色名。留空表示当前环境不能审核。 */
    private String roleName = "";
    /** 只使用 IMDSv2 获取临时凭证。 */
    private boolean disableImdsV1 = true;
    /** 连接超时，毫秒。 */
    private int connectTimeoutMillis = 3000;
    /** 读取超时，毫秒。读取超时不重试，避免同一张图重复计费。 */
    private int readTimeoutMillis = 6000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = region;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getService() {
        return service;
    }

    public void setService(String service) {
        this.service = service;
    }

    public String getRoleName() {
        return roleName;
    }

    public void setRoleName(String roleName) {
        this.roleName = roleName;
    }

    public boolean isDisableImdsV1() {
        return disableImdsV1;
    }

    public void setDisableImdsV1(boolean disableImdsV1) {
        this.disableImdsV1 = disableImdsV1;
    }

    public int getConnectTimeoutMillis() {
        return connectTimeoutMillis;
    }

    public void setConnectTimeoutMillis(int connectTimeoutMillis) {
        this.connectTimeoutMillis = connectTimeoutMillis;
    }

    public int getReadTimeoutMillis() {
        return readTimeoutMillis;
    }

    public void setReadTimeoutMillis(int readTimeoutMillis) {
        this.readTimeoutMillis = readTimeoutMillis;
    }
}
