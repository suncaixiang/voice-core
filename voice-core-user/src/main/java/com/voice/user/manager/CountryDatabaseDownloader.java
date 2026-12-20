package com.voice.user.manager;

import com.voice.infrastructure.config.VoiceProperties;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;

/**
 * 按条件下载国家库与摘要文件，限制响应大小并避免重定向泄露认证信息。
 *
 * @author scx
 */
class CountryDatabaseDownloader {
    /** 压缩包大小上限。 */
    private static final long MAX_ARCHIVE_BYTES = 32L * 1024 * 1024;

    /** 校验文件大小上限。 */
    private static final long MAX_CHECKSUM_BYTES = 512;

    /** 跟随跳转的最大次数。 */
    private static final int MAX_REDIRECTS = 5;

    /** 下载客户端。 */
    private final HttpClient http;
    /** 归档地址。 */
    private final URI archiveUrl;
    /** 校验文件地址。 */
    private final URI checksumUrl;
    /** 本轮下载配置。 */
    private final VoiceProperties.Geo geo;

    /** 固定本轮下载客户端、服务地址和认证配置。 */
    CountryDatabaseDownloader(HttpClient http, URI archiveUrl, URI checksumUrl, VoiceProperties.Geo geo) {
        this.http = http;
        this.archiveUrl = archiveUrl;
        this.checksumUrl = checksumUrl;
        this.geo = geo;
    }

    /** 下载归档，未修改时不请求校验文件。 */
    Fetched download(Path archive, String since) throws IOException, InterruptedException {
        return fetch(archiveUrl, archive, since, MAX_ARCHIVE_BYTES);
    }

    /** 按单独的大小上限下载摘要文件，必须返回完整内容。 */
    void downloadChecksum(Path checksumFile) throws IOException, InterruptedException {
        Fetched checksum = fetch(checksumUrl, checksumFile, null, MAX_CHECKSUM_BYTES);
        // 校验文件不接受 304。没有正文就无法核对压缩包。
        if (checksum.file() == null) {
            throw new IOException("checksum");
        }
    }

    /** 按跳转次数限制读取响应，后续请求不再携带认证信息。 */
    private Fetched fetch(URI start, Path dest, String ifModifiedSince, long maxBytes)
            throws IOException, InterruptedException {
        URI current = start;
        boolean sendAuth = true;
        Fetched fetched = null;
        int hop = 0;
        while (fetched == null && hop < MAX_REDIRECTS) {
            hop++;
            HttpResponse<InputStream> response = sendGet(current, sendAuth, ifModifiedSince);
            fetched = readFetched(response, dest, ifModifiedSince, maxBytes);
            if (fetched == null) {
                // 跳转后的地址是预签名链接，不能再带 Basic Auth。
                current = nextLocation(current, response);
                sendAuth = false;
            }
        }
        // 跳转次数用尽仍没有正文，避免跟着开放重定向一直走。
        if (fetched == null) {
            throw new IOException("redirects");
        }
        return fetched;
    }

    /** 首次请求带下载凭据，已有本地版本时传递条件请求头。 */
    private HttpResponse<InputStream> sendGet(URI uri, boolean sendAuth, String ifModifiedSince)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMinutes(2))
                .GET();
        if (sendAuth) {
            builder.header("Authorization", authorization());
            // 只有带鉴权的第一跳才发条件请求。跳转后的预签名地址不认这个头。
            if (ifModifiedSince != null && !ifModifiedSince.isBlank()) {
                builder.header("If-Modified-Since", ifModifiedSince);
            }
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
    }

    /** 按状态码处理未修改、跳转和下载，所有分支均关闭响应流。 */
    private Fetched readFetched(HttpResponse<InputStream> response, Path dest, String ifModifiedSince, long maxBytes)
            throws IOException {
        int status = response.statusCode();
        if (status == 304) {
            closeQuietly(response.body());
            // 未修改时没有新文件，沿用上次记下的 Last-Modified。
            return new Fetched(null, ifModifiedSince);
        }
        if (redirect(status)) {
            closeQuietly(response.body());
            // 返回空让外层去读 Location，正文不能在这里消费掉。
            return null;
        }
        // 其它状态没有可用的库，不能把错误页写成 mmdb。
        if (status != 200) {
            closeQuietly(response.body());
            throw new IOException("status " + status);
        }
        String lastModified = response.headers().firstValue("Last-Modified").orElse(null);
        try (InputStream in = response.body()) {
            CountryDatabaseFiles.copyLimited(in, dest, maxBytes);
        }
        return new Fetched(dest, lastModified);
    }

    /** 用当前配置构建下载站点的认证请求头。 */
    private String authorization() {
        String token = geo.getAccountId() + ":" + geo.getLicenseKey();
        return "Basic " + Base64.getEncoder().encodeToString(token.getBytes(StandardCharsets.UTF_8));
    }

    /** 将相对跳转解析为完整地址并检查协议。 */
    private static URI nextLocation(URI current, HttpResponse<?> response) throws IOException {
        String location = response.headers().firstValue("Location").orElse("");
        // 没有 Location 的 3xx 无法继续，也不能把当前地址再请求一次。
        if (location.isBlank()) {
            throw new IOException("redirect");
        }
        URI next;
        try {
            next = current.resolve(location);
        } catch (IllegalArgumentException ex) {
            // 非法 Location 不当成网络抖动重试。
            throw new IOException("redirect", ex);
        }
        // 没有主机或跳到不安全地址时停住，避免带着下载跟着开放重定向走。
        if (next.getHost() == null || !safeRedirect(current, next)) {
            throw new IOException("redirect");
        }
        return next;
    }

    /** 公网跳转仅允许 HTTPS，本机测试允许回环地址之间的 HTTP 跳转。 */
    private static boolean safeRedirect(URI from, URI to) {
        String scheme = to.getScheme();
        // 正式下载只跟随 https。http 只留给本机测试。
        if ("https".equalsIgnoreCase(scheme)) {
            return true;
        }
        return "http".equalsIgnoreCase(scheme)
                && "http".equalsIgnoreCase(from.getScheme())
                && loopback(from.getHost())
                && loopback(to.getHost());
    }

    /** 判断主机是否指向回环地址，解析失败时拒绝。 */
    private static boolean loopback(String host) {
        // 空主机不能当本机，否则 http 跳转会被放开。
        if (host == null || host.isBlank()) {
            return false;
        }
        // localhost 不解析，避免测试环境 DNS 被改掉后不再认本机。
        if ("localhost".equalsIgnoreCase(host)) {
            return true;
        }
        try {
            return InetAddress.getByName(host).isLoopbackAddress();
        } catch (UnknownHostException ex) {
            // 解析不了就不当回环，http 跳转直接拒绝。
            return false;
        }
    }

    /** 识别需要重新发起下载的重定向状态码。 */
    private static boolean redirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    /** 不消费响应体时主动释放连接。 */
    private static void closeQuietly(InputStream in) {
        // 304 和跳转的响应体也要关掉，否则连接池会被占住。
        if (in == null) {
            return;
        }
        try {
            in.close();
        } catch (IOException ignored) {
            // 关闭失败不影响这次下载的成败。
        }
    }

    /**
     * 一次 GET 的结果。未修改时没有文件。
     *
     *
     * @author scx
     * @param file 落盘路径，304 时为空
     * @param lastModified 响应里的 Last-Modified，可能为空
     */
    record Fetched(Path file, String lastModified) {
    }
}
