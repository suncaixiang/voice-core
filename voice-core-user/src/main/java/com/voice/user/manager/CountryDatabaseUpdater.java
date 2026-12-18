package com.voice.user.manager;

import com.voice.infrastructure.config.VoiceProperties;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 从 MaxMind 拉取 GeoLite2-Country 并热替换。失败只打日志，不挡住登录。
 *
 * @author scx
 */
@Component
public class CountryDatabaseUpdater {
    /** 下载和替换失败只打日志，不抛给登录。 */
    private static final Logger LOG = LoggerFactory.getLogger(CountryDatabaseUpdater.class);
    /** GeoLite2-Country 压缩包地址。 */
    private static final URI ARCHIVE_URL = URI.create(
            "https://download.maxmind.com/geoip/databases/GeoLite2-Country/download?suffix=tar.gz");
    /** 压缩包 sha256 地址。 */
    private static final URI CHECKSUM_URL = URI.create(
            "https://download.maxmind.com/geoip/databases/GeoLite2-Country/download?suffix=tar.gz.sha256");
    /** 压缩包大小上限。 */
    private static final long MAX_ARCHIVE_BYTES = 32L * 1024 * 1024;
    /** 校验文件大小上限。 */
    private static final long MAX_CHECKSUM_BYTES = 512;
    /** 跟随跳转的最大次数。 */
    private static final int MAX_REDIRECTS = 5;
    /** 读取落盘路径和 MaxMind 账号。 */
    @Resource
    private VoiceProperties properties;
    /** 下载完成后热替换 reader。 */
    @Resource
    private CountryLookup countries;
    /** 下载客户端。不自动跟随跳转，避免把 Basic Auth 带到预签名地址。 */
    private final HttpClient http;
    /** 压缩包下载地址，测试时可换成本地服务。 */
    private final URI archiveUrl;
    /** 校验文件下载地址。 */
    private final URI checksumUrl;
    /** 同一时刻只跑一次更新。 */
    private final AtomicBoolean busy = new AtomicBoolean(false);

    /**
     * 生产用官方地址。
     */
    public CountryDatabaseUpdater() {
        this(newClient(), ARCHIVE_URL, CHECKSUM_URL);
    }

    /**
     * 测试用指定地址。
     *
     * @param http 客户端
     * @param archiveUrl 压缩包地址
     * @param checksumUrl 校验文件地址
     */
    CountryDatabaseUpdater(HttpClient http, URI archiveUrl, URI checksumUrl) {
        this.http = http;
        this.archiveUrl = archiveUrl;
        this.checksumUrl = checksumUrl;
    }

    /**
     * 启动后由调度线程拉一次。已有文件先由 {@link CountryLookup} 打开。
     */
    @Scheduled(initialDelay = 1, fixedDelayString = "P3650D")
    public void startupRefresh() {
        refreshQuietly();
    }

    /**
     * 周二、周五 GMT+3 凌晨更新。没发新版则跳过。
     */
    @Scheduled(cron = "0 0 3 * * TUE,FRI", zone = "GMT+3")
    public void scheduledRefresh() {
        refreshQuietly();
    }

    /**
     * 下载失败只记日志。
     */
    void refreshQuietly() {
        // 上一轮还在下载时不再叠一次，避免两份临时文件同时替换。
        if (!busy.compareAndSet(false, true)) {
            return;
        }
        try {
            refresh();
        } catch (InterruptedException ex) {
            // 调度线程被打断只记日志，登录不依赖这次更新。
            LOG.warn("country database update interrupted");
        } catch (Exception ex) {
            // 下载或校验失败不能抛给启动和登录。
            LOG.warn("country database update failed", ex);
        } finally {
            busy.set(false);
        }
    }

    /**
     * 有账号和密钥时才下载。未更新或未配置时返回 false。
     *
     * @return 是否换成了新文件
     * @throws IOException 下载、校验或落盘失败
     * @throws InterruptedException 等待远程或 tar 时被打断
     */
    boolean refresh() throws IOException, InterruptedException {
        Path target = configuredTarget();
        Path parent = target == null ? null : target.getParent();
        // 没配路径或路径没有父目录时不下载，登录继续用现有库。
        if (target == null || parent == null) {
            return false;
        }
        Files.createDirectories(parent);
        Path archive = Files.createTempFile(parent, "geoip-", ".tar.gz");
        Path checksumFile = Files.createTempFile(parent, "geoip-", ".sha256");
        try {
            Fetched fetched = fetch(archiveUrl, archive, ifModifiedSince(target), MAX_ARCHIVE_BYTES);
            // 304 没有新文件，不必再下校验和替换。
            if (fetched.file() == null) {
                LOG.info("country database not modified");
                return false;
            }
            downloadChecksum(checksumFile);
            verifyChecksum(archive, checksumFile);
            install(archive, target, fetched.lastModified());
            LOG.info("country database replaced");
            return true;
        } finally {
            CountryDatabaseFiles.deleteTree(archive);
            CountryDatabaseFiles.deleteTree(checksumFile);
        }
    }

    private Path configuredTarget() {
        VoiceProperties.Geo geo = properties.getGeo();
        // 路径、账号、密钥缺一不可。缺了就当没启用离线库。
        if (blank(geo.getCountryDb()) || blank(geo.getAccountId()) || blank(geo.getLicenseKey())) {
            return null;
        }
        Path target = Path.of(geo.getCountryDb());
        // 没有父目录就无法放临时文件，也不能原子替换。
        if (target.getParent() == null) {
            LOG.warn("country database path has no directory");
            return null;
        }
        return target;
    }

    private void downloadChecksum(Path checksumFile) throws IOException, InterruptedException {
        Fetched checksum = fetch(checksumUrl, checksumFile, null, MAX_CHECKSUM_BYTES);
        // 校验文件不接受 304。没有正文就无法核对压缩包。
        if (checksum.file() == null) {
            throw new IOException("checksum");
        }
    }

    private void verifyChecksum(Path archive, Path checksumFile) throws IOException {
        String expected = CountryDatabaseFiles.parseSha256(Files.readString(checksumFile, StandardCharsets.UTF_8));
        // 摘要不一致说明包被换过或下坏了，不能解压进正式路径。
        if (!expected.equals(CountryDatabaseFiles.sha256(archive))) {
            throw new IOException("checksum mismatch");
        }
    }

    private void install(Path archive, Path target, String lastModified) throws IOException, InterruptedException {
        Path parent = target.getParent();
        // 解压目录必须和目标库同目录，跨盘替换做不到原子。
        if (parent == null) {
            throw new IOException("path");
        }
        Path unpack = Files.createTempDirectory(parent, "geoip-unpack-");
        try {
            Path extracted = CountryDatabaseFiles.extractMmdb(archive, unpack);
            CountryDatabaseFiles.replaceAtomically(extracted, target);
            countries.reload();
            writeLastModified(target, lastModified);
        } finally {
            CountryDatabaseFiles.deleteTree(unpack);
        }
    }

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

    private String authorization() {
        VoiceProperties.Geo geo = properties.getGeo();
        String token = geo.getAccountId() + ":" + geo.getLicenseKey();
        return "Basic " + Base64.getEncoder().encodeToString(token.getBytes(StandardCharsets.UTF_8));
    }

    private static String ifModifiedSince(Path target) throws IOException {
        Path side = lastModifiedFile(target);
        if (Files.isRegularFile(side)) {
            String value = Files.readString(side, StandardCharsets.UTF_8).strip();
            // 旁路文件里记的是上次响应头，比本地 mtime 更接近服务端时间。
            if (!value.isEmpty()) {
                return value;
            }
        }
        // 没有旁路记录时用文件时间，避免每次都全量下载已有的库。
        if (Files.isRegularFile(target)) {
            return DateTimeFormatter.RFC_1123_DATE_TIME
                    .withZone(ZoneOffset.UTC)
                    .withLocale(Locale.US)
                    .format(Files.getLastModifiedTime(target).toInstant());
        }
        return null;
    }

    private static void writeLastModified(Path target, String lastModified) throws IOException {
        // 响应没带 Last-Modified 时不写空文件，下次仍可用 mtime。
        if (lastModified == null || lastModified.isBlank()) {
            return;
        }
        Files.writeString(lastModifiedFile(target), lastModified.strip(), StandardCharsets.UTF_8);
    }

    private static Path lastModifiedFile(Path target) {
        return Path.of(target.toString() + ".last-modified");
    }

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

    private static boolean redirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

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

    private static HttpClient newClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * 一次 GET 的结果。未修改时没有文件。
     *
     *
     * @author scx
     * @param file 落盘路径，304 时为空
     * @param lastModified 响应里的 Last-Modified，可能为空
     */
    private record Fetched(Path file, String lastModified) {
    }
}
