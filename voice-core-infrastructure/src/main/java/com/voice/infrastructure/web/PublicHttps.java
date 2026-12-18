package com.voice.infrastructure.web;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;

/**
 * 公网 https 地址。内网、本机和云元数据地址都不接受。下载时不跟随重定向。
 *
 * @author scx
 */
public final class PublicHttps {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private PublicHttps() {
    }

    /**
     * 下载公网 https 内容。域名会做解析，内网地址直接拒绝。
     *
     * @param url 地址
     * @param maxUrlLength 地址最大长度
     * @param maxBytes 内容最大字节数
     * @return 响应内容
     * @throws IOException 连接或读取失败
     * @throws IllegalArgumentException 地址不合格
     * @throws IllegalStateException 状态不是 200，或内容为空、超过大小
     */
    public static byte[] read(String url, int maxUrlLength, int maxBytes) throws IOException {
        URI uri = parse(url, maxUrlLength, true);
        // 不合格地址不发出请求，避免去连内网或云元数据。
        if (uri == null) {
            throw new IllegalArgumentException("url");
        }
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8)).GET().build();
        HttpResponse<InputStream> response;
        try {
            response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException ex) {
            // 恢复中断标记，让上层还能停掉这次下载。
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", ex);
        }
        try (InputStream in = response.body()) {
            // 重定向不跟随，3xx 和错误页都不能当成图片内容。
            if (response.statusCode() != 200) {
                throw new IllegalStateException("status");
            }
            byte[] body = in.readNBytes(maxBytes + 1);
            // 空内容和超限都拒绝。多读 1 字节用来发现超过上限，避免把截断的图当成完整文件。
            if (body.length == 0 || body.length > maxBytes) {
                throw new IllegalStateException("size");
            }
            return body;
        }
    }

    /**
     * 校验地址。不合格时返回空。
     *
     * @param url 待校验地址
     * @param maxLength 最大长度
     * @param resolveNames 为真时解析域名，解析到内网也拒绝。内容安全只解析 IP 形式的主机，避免每次审核都查 DNS
     * @return 合格地址，不合格时为空
     */
    public static URI parse(String url, int maxLength, boolean resolveNames) {
        // 超长地址不解析，防止异常长的字符串进 URI。
        if (url == null || url.isBlank() || url.length() > maxLength) {
            return null;
        }
        URI uri;
        try {
            uri = URI.create(url.strip());
        } catch (IllegalArgumentException ex) {
            // 非法 URI 按不合格返回空，由调用方决定拒绝文案。
            return null;
        }
        // 只接受没有账号口令的 https。http 和带 userinfo 的地址能用来绕过主机检查。
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isBlank() || uri.getUserInfo() != null) {
            return null;
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        // 本机、内网和云元数据即使写成 https 也不能拉。
        if (forbidden(host, resolveNames)) {
            return null;
        }
        return uri;
    }

    private static boolean forbidden(String host, boolean resolveNames) {
        // 这些主机名不依赖 DNS 就能确定是本机或元数据。
        if ("localhost".equals(host) || host.endsWith(".localhost") || host.endsWith(".local")
                || "169.254.169.254".equals(host) || "metadata.google.internal".equals(host)) {
            return true;
        }
        boolean numeric = host.indexOf(':') >= 0 || host.chars().allMatch(ch -> Character.isDigit(ch) || ch == '.');
        // 内容安全只拦 IP 形式的内网主机。普通域名留给对端去拉，避免每次审核都查 DNS。
        if (!resolveNames && !numeric) {
            return false;
        }
        try {
            // 域名可能解析到多个地址，有一个落到内网就整段拒绝。
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress()) {
                    return true;
                }
            }
            return false;
        } catch (UnknownHostException ex) {
            // 解析不了的主机不能当成公网放行。
            return true;
        }
    }
}
