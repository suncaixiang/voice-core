package com.voice.infrastructure.agora;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.JsonUtils;
import com.voice.infrastructure.agora.model.AgoraChatUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * 声网国际站 Chat REST。连接失败最多再试一次，读超时不重试。日志不打印证书和 Token。
 *
 * @author scx
 */
final class AgoraChatRestClient implements AgoraChatClient {
    /** 日志。不打印证书和 Token。 */
    private static final Logger LOG = LoggerFactory.getLogger(AgoraChatRestClient.class);
    /** 项目配置。 */
    private final AgoraChatProperties properties;
    /** JSON。 */
    private final ObjectMapper json;
    /** HTTP。 */
    private final AgoraChatTransport http;

    AgoraChatRestClient(AgoraChatProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
        this.http = new AgoraChatTransport(properties);
    }

    @Override
    public boolean ready() {
        return true;
    }

    @Override
    public String appId() {
        return http.appId();
    }

    @Override
    public String userToken(String username, Duration ttl) {
        return AgoraChatTokens.userToken(properties, username, ttl);
    }

    @Override
    public AgoraChatUser register(String username) {
        HttpResponse<String> response = http.exchange("POST", "/users",
                JsonUtils.write(json, json.createObjectNode().put("username", username)), username);
        // 只有 200 的响应体带新建用户。重复用户是 400，不能在这里解析。
        if (response.statusCode() == 200) {
            return user(response.body(), username);
        }
        // 重复注册按已有用户成功，避免并发创建把同一个 username 判失败。
        if (duplicate(response)) {
            AgoraChatUser existing = get(username);
            // 查不到时不能假装注册成功，否则本地会记下一个声网没有的用户。
            if (existing != null) {
                return existing;
            }
        }
        throw failed(response.statusCode(), username);
    }

    @Override
    public AgoraChatUser get(String username) {
        HttpResponse<String> response = http.exchange("GET", "/users/" + AgoraChatTransport.encode(username), null, username);
        // 只有 200 的响应体带用户实体。404 是没有这个用户，不是故障。
        if (response.statusCode() == 200) {
            return user(response.body(), username);
        }
        // 声网没有这个用户时返回空，由调用方决定要不要注册，不当成故障。
        if (response.statusCode() == 404) {
            return null;
        }
        throw failed(response.statusCode(), username);
    }

    @Override
    public void block(String owner, String peer) {
        String path = blockPath(owner);
        ObjectNode body = json.createObjectNode();
        body.putArray("usernames").add(peer);
        var response = http.exchange("POST", path, JsonUtils.write(json, body), owner);
        // 超时后的重试可能已生效，失败时以远端当前名单为准。
        if (response.statusCode() != 200 && !blocked(owner, peer)) {
            throw failed(response.statusCode(), owner);
        }
    }

    @Override
    public void unblock(String owner, String peer) {
        String path = blockPath(owner) + "/" + AgoraChatTransport.encode(peer);
        var response = http.exchange("DELETE", path, null, owner);
        if (response.statusCode() != 200 && blocked(owner, peer)) {
            throw failed(response.statusCode(), owner);
        }
    }

    /** 仅在远端操作结果不明确时复核，响应缺失不能视为空名单。 */
    private boolean blocked(String owner, String peer) {
        var response = http.exchange("GET", blockPath(owner), null, owner);
        requireOk(response, owner);
        var data = JsonUtils.readRequired(json, response.body(), ObjectNode.class).path("data");
        if (!data.isArray()) {
            throw failed(response.statusCode(), owner);
        }
        for (JsonNode value : data) {
            if (peer.equals(value.asText())) {
                return true;
            }
        }
        return false;
    }

    /** 声网单人黑名单资源。 */
    private static String blockPath(String owner) {
        return "/users/" + AgoraChatTransport.encode(owner) + "/blocks/users";
    }

    @Override
    public void deactivate(String username) {
        requireOk(http.exchange("POST", "/users/" + AgoraChatTransport.encode(username) + "/deactivate", "{}", username), username);
    }

    @Override
    public void activate(String username) {
        requireOk(http.exchange("POST", "/users/" + AgoraChatTransport.encode(username) + "/activate", "{}", username), username);
    }

    @Override
    public void disconnect(String username) {
        http.exchange("GET", "/users/" + AgoraChatTransport.encode(username) + "/disconnect", null, username);
    }

    @Override
    public void delete(String username) {
        HttpResponse<String> response = http.exchange("DELETE", "/users/" + AgoraChatTransport.encode(username), null, username);
        // 用户已经不在声网时，删除按成功，注销流程不用重试。
        if (response.statusCode() == 404) {
            return;
        }
        if (response.statusCode() != 200) {
            throw failed(response.statusCode(), username);
        }
    }

    @Override
    public void sendCustom(String from, List<String> to, String event, Map<String, String> extra) {
        ObjectNode body = json.createObjectNode();
        body.put("from", from);
        ArrayNode targets = body.putArray("to");
        // 没有接收人时仍发空数组，避免把 null 写进 JSON 让声网拒收。
        if (to != null) {
            to.forEach(targets::add);
        }
        body.put("type", "custom");
        ObjectNode custom = body.putObject("body");
        // 事件名缺省时不能写 null，声网自定义消息要求字符串。
        custom.put("customEvent", event == null ? "" : event);
        ObjectNode exts = custom.putObject("customExts");
        // 没有扩展字段时留空对象，不把 null 放进 customExts。
        if (extra != null) {
            extra.forEach(exts::put);
        }
        HttpResponse<String> response = http.exchange("POST", "/messages/users", JsonUtils.write(json, body), from);
        // 自定义消息没有 404 可当成成功，非 200 都是没发出去。
        if (response.statusCode() != 200) {
            throw failed(response.statusCode(), from);
        }
    }

    private AgoraChatUser user(String body, String username) {
        try {
            // 空响应当成没有实体，避免对 null 解析。
            String content = body == null || body.isBlank() ? "{}" : body;
            JsonNode entities = JsonUtils.readRequired(json, content, JsonNode.class).path("entities");
            // 声网有时返回空数组，没有第一条就不能取 uuid。
            JsonNode first = entities.isArray() && entities.size() > 0 ? entities.get(0) : json.missingNode();
            String uuid = text(first, "uuid");
            String name = text(first, "username");
            // 响应没带 activated 时按仍可用。显式 false 才是停用。
            boolean activated = !first.has("activated") || first.path("activated").asBoolean(true);
            // 响应里的用户名为空时用请求的 username，避免本地记下一个空号。
            return new AgoraChatUser(name.isBlank() ? username : name, uuid, activated);
        } catch (Exception ex) {
            // 响应解析不了就没有可用用户，不能把半截字段当成注册成功。
            LOG.warn("声网 Chat 响应无法解析 username={}", username);
            throw new BizException(ErrorCode.IM_UNAVAILABLE, ErrorCode.IM_UNAVAILABLE.message(), ex);
        }
    }

    private boolean duplicate(HttpResponse<String> response) {
        // 重复用户声网返回 400。其他状态不是“已经存在”。
        if (response.statusCode() != 400) {
            return false;
        }
        // 空响应不能当成重复，否则会去查一个可能不存在的用户后误报成功。
        String body = response.body() == null ? "" : response.body().toLowerCase();
        return body.contains("duplicate") || body.contains("already_exists") || body.contains("already exist");
    }

    private void requireOk(HttpResponse<String> response, String username) {
        // 停用和启用没有“已经是这个状态”的成功码，非 200 都当没改成。
        if (response.statusCode() != 200) {
            throw failed(response.statusCode(), username);
        }
    }

    private BizException failed(int status, String username) {
        LOG.warn("声网 Chat 失败 host={} username={} status={}", http.host(), username, status);
        return AgoraChatTransport.unavailable();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        // 缺字段和 JSON null 都当成空串，避免把 "null" 写进用户号。
        return value.isMissingNode() || value.isNull() ? "" : value.asText("");
    }
}
