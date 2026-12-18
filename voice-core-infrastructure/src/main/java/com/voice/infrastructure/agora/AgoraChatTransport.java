package com.voice.infrastructure.agora;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 声网 Chat HTTP。连接失败再试一次。日志不打印 Token。
 *
 * @author scx
 */
final class AgoraChatTransport {
    /** 日志。 */
    private static final Logger LOG = LoggerFactory.getLogger(AgoraChatTransport.class);
    /** 项目配置。 */
    private final AgoraChatProperties properties;
    /** HTTP 客户端。 */
    private final HttpClient http;
    /** 缓存 App Token。 */
    private final ReentrantLock lock = new ReentrantLock();
    /** 当前 App Token。空表示还没签发。 */
    private String cachedAppToken = "";
    /** 缓存过期时间。提前 60 秒刷新。 */
    private Instant cachedUntil = Instant.EPOCH;

    AgoraChatTransport(AgoraChatProperties properties) {
        this.properties = properties;
        this.http = HttpClient.newBuilder()
                // 超时配成 0 或负数时客户端会拒绝创建，抬到 1 毫秒。
                .connectTimeout(Duration.ofMillis(Math.max(1, properties.getConnectTimeoutMillis())))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * REST 根路径，含 host 和 app-id。
     */
    String base() {
        return "https://" + host() + "/app-id/" + encode(appId());
    }

    /**
     * 声网 App ID。
     */
    String appId() {
        // 没配 AppId 时不能对 null 调 strip，空串留给签发侧拒绝。
        return properties.getAppId() == null ? "" : properties.getAppId().strip();
    }

    /**
     * REST 域名。去掉协议和路径。
     */
    String host() {
        // 没配域名时不能对 null 调 strip。
        String raw = properties.getRestHost() == null ? "" : properties.getRestHost().strip();
        // 配置里有人会带上协议，拼 REST 根路径时必须去掉，否则主机名重复。
        if (raw.startsWith("https://")) {
            raw = raw.substring("https://".length());
        } else if (raw.startsWith("http://")) {
            raw = raw.substring("http://".length());
        }
        int slash = raw.indexOf('/');
        // 域名后面的路径不能留，app-id 由 base() 自己拼。
        return slash < 0 ? raw : raw.substring(0, slash);
    }

    /**
     * 发一次 REST。连接失败再试一次。
     */
    HttpResponse<String> exchange(String method, String path, String jsonBody, String username) {
        try {
            return call(method, path, jsonBody);
        } catch (Exception first) {
            // 读超时和业务错误不重试。对端可能已经处理过，再打一次会重复注册或发消息。
            if (!connectFailure(first)) {
                LOG.warn("声网 Chat 调用失败 host={} username={} reason={}", host(), username, safeReason(first));
                throw unavailable(first);
            }
            LOG.warn("声网 Chat 连接失败，重试一次 host={} username={}", host(), username);
            try {
                return call(method, path, jsonBody);
            } catch (Exception retry) {
                // 重试仍失败时保留两次原因，方便区分是同一类连接问题。
                LOG.warn("声网 Chat 重试失败 host={} username={} reason={}", host(), username, safeReason(retry));
                first.addSuppressed(retry);
                throw unavailable(first);
            }
        }
    }

    /**
     * 路径片段编码。
     */
    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /**
     * 声网暂时不可用。
     */
    static BizException unavailable() {
        return new BizException(ErrorCode.IM_UNAVAILABLE);
    }

    private HttpResponse<String> call(String method, String path, String jsonBody) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base() + path))
                // 读超时配成 0 时请求会立刻失败，抬到 1 毫秒。读超时本身不重试。
                .timeout(Duration.ofMillis(Math.max(1, properties.getReadTimeoutMillis())))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + appToken());
        attachBody(builder, method, jsonBody);
        HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        rejectTransient(response.statusCode());
        return response;
    }

    private void attachBody(HttpRequest.Builder builder, String method, String jsonBody) {
        // GET 和没有正文的请求不能带 Content-Type，否则声网会按 JSON 去解析空体。
        if (jsonBody != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
            return;
        }
        builder.method(method, HttpRequest.BodyPublishers.noBody());
    }

    private void rejectTransient(int status) {
        // 鉴权失败不重试。证书或 Token 错了，再打一次结果一样。
        if (status == 401 || status == 403) {
            LOG.warn("声网 Chat 鉴权失败 host={} status={}", host(), status);
            throw unavailable();
        }
        // 限流单独走 429，不能和声网宕机混成同一个错误。
        if (status == 429) {
            LOG.warn("声网 Chat 暂时不可用 host={} status={}", host(), status);
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
        // 5xx 是对端故障。4xx 里除鉴权和限流外留给调用方按业务码处理。
        if (status >= 500) {
            LOG.warn("声网 Chat 暂时不可用 host={} status={}", host(), status);
            throw unavailable();
        }
    }

    private String appToken() {
        Instant now = Instant.now();
        lock.lock();
        try {
            // 提前 60 秒刷新。过期边缘上的请求不能拿着即将失效的 Token 打 REST。
            if (!cachedAppToken.isEmpty() && now.isBefore(cachedUntil)) {
                return cachedAppToken;
            }
            String token = AgoraChatTokens.appToken(properties);
            int seconds = AgoraChatTokens.seconds(properties.getAppTokenTtl());
            cachedAppToken = token;
            // 有效期扣掉 60 秒后至少留 1 秒，避免配成很短时缓存立刻过期又连签。
            cachedUntil = now.plusSeconds(Math.max(1, seconds - 60));
            return token;
        } finally {
            lock.unlock();
        }
    }

    private static BizException unavailable(Exception cause) {
        return new BizException(ErrorCode.IM_UNAVAILABLE, ErrorCode.IM_UNAVAILABLE.message(), cause);
    }

    private static boolean connectFailure(Exception ex) {
        Throwable current = ex;
        // 失败原因可能包在 cause 里，只看最外层会把连接失败当成不可重试。
        while (current != null) {
            if (current instanceof ConnectException || current instanceof UnknownHostException) {
                return true;
            }
            String message = current.getMessage() == null ? "" : current.getMessage();
            // JDK 有时只在消息里写连接超时，类型仍是普通 IOException。
            if (message.contains("Connect timed out") || message.contains("Connection refused")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static String safeReason(Exception ex) {
        // 日志只留类别，不把可能含地址或响应体的原文打出来。
        if (ex instanceof java.net.http.HttpTimeoutException) {
            return "read-timeout";
        }
        if (ex instanceof ConnectException) {
            return "connect";
        }
        if (ex instanceof UnknownHostException) {
            return "host";
        }
        return ex.getClass().getSimpleName();
    }
}
