package com.voice.user.manager;

import com.voice.infrastructure.config.VoiceProperties;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 在应用启动和定时计划触发本机国家库更新，合并重叠任务。
 *
 * @author scx
 */
public class CountryDatabaseUpdater {
    /** 下载和替换失败只打日志，不抛给登录。 */
    private static final Logger LOG = LoggerFactory.getLogger(CountryDatabaseUpdater.class);
    /** GeoLite2-Country 压缩包地址。 */
    private static final URI ARCHIVE_URL = URI.create(
            "https://download.maxmind.com/geoip/databases/GeoLite2-Country/download?suffix=tar.gz");
    /** 压缩包 sha256 地址。 */
    private static final URI CHECKSUM_URL = URI.create(
            "https://download.maxmind.com/geoip/databases/GeoLite2-Country/download?suffix=tar.gz.sha256");

    /** 读取落盘路径和 MaxMind 账号。 */
    @Resource
    private VoiceProperties properties;
    /** 下载完成后热替换 reader。 */
    @Resource
    private CountryLookup countries;
    /** 远端下载不占用调度线程。 */
    @Resource(name = "geoWorker")
    private org.springframework.core.task.TaskExecutor worker;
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
        submit();
    }

    /**
     * 周二、周五 GMT+3 凌晨更新。没发新版则跳过。
     */
    @Scheduled(cron = "0 0 3 * * TUE,FRI", zone = "GMT+3")
    public void scheduledRefresh() {
        submit();
    }

    /** 启动和定时任务共享一个占位，等待线程执行时也不重复入队。 */
    private void submit() {
        if (!busy.compareAndSet(false, true)) {
            return;
        }
        try {
            worker.execute(this::refreshQuietly);
        } catch (RuntimeException ex) {
            busy.set(false);
            LOG.warn("country database task rejected", ex);
        }
    }

    /** 下载失败只记日志，释放占位供下次触发。 */
    private void refreshQuietly() {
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
        if (target == null) {
            return false;
        }
        var downloader = new CountryDatabaseDownloader(http, archiveUrl, checksumUrl, properties.getGeo());
        return new CountryDatabaseInstaller(downloader, countries).refresh(target);
    }

    /** 读取完整下载配置，未启用时跳过本轮。 */
    private Path configuredTarget() {
        VoiceProperties.Geo geo = properties.getGeo();
        // 路径、账号、密钥缺一不可。缺了就当没启用离线库。
        if (blank(geo.getCountryDb()) || blank(geo.getAccountId()) || blank(geo.getLicenseKey())) {
            return null;
        }
        return Path.of(geo.getCountryDb());
    }

    /** 缺失或空白均视为未配置。 */
    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    /** 禁止自动跳转，由下载器控制凭证范围。 */
    private static HttpClient newClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }
}
