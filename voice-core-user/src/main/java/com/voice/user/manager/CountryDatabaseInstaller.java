package com.voice.user.manager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 负责临时文件、核验摘要和本地国家库替换，成功后沿用原读库重载流程。
 *
 * @author scx
 */
class CountryDatabaseInstaller {
    /** 下载和替换失败只打日志，不抛给登录。 */
    private static final Logger LOG = LoggerFactory.getLogger(CountryDatabaseInstaller.class);

    /** 归档与摘要下载。 */
    private final CountryDatabaseDownloader downloader;
    /** 本机国家库读取器。 */
    private final CountryLookup countries;

    /** 注入本轮下载器和常驻的国家库读取器。 */
    CountryDatabaseInstaller(CountryDatabaseDownloader downloader, CountryLookup countries) {
        this.downloader = downloader;
        this.countries = countries;
    }

    /** 每个临时文件创建后立即纳入清理范围，未修改时跳过安装。 */
    boolean refresh(Path target) throws IOException, InterruptedException {
        Path parent = target.getParent();
        if (parent == null) {
            LOG.warn("country database path has no directory");
            return false;
        }
        Files.createDirectories(parent);
        Path archive = Files.createTempFile(parent, "geoip-", ".tar.gz");
        try {
            var fetched = downloader.download(archive, ifModifiedSince(target));
            if (fetched.file() == null) {
                LOG.info("country database not modified");
                return false;
            }
            Path checksum = Files.createTempFile(parent, "geoip-", ".sha256");
            try {
                downloader.downloadChecksum(checksum);
                verifyChecksum(archive, checksum);
            } finally {
                CountryDatabaseFiles.deleteTree(checksum);
            }
            install(archive, target, parent, fetched.lastModified());
            LOG.info("country database replaced");
            return true;
        } finally {
            CountryDatabaseFiles.deleteTree(archive);
        }
    }

    /** 核验摘要，摘要不匹配时不替换本地库。 */
    private void verifyChecksum(Path archive, Path checksumFile) throws IOException {
        String expected = CountryDatabaseFiles.parseSha256(Files.readString(checksumFile, StandardCharsets.UTF_8));
        // 摘要不一致说明包被换过或下坏了，不能解压进正式路径。
        if (!expected.equals(CountryDatabaseFiles.sha256(archive))) {
            throw new IOException("checksum mismatch");
        }
    }

    /** 解压并替换本地库，通知读取器重载后记录下载时间。 */
    private void install(Path archive, Path target, Path parent, String lastModified) throws IOException, InterruptedException {
        // 解压目录和目标库在同一目录，避免跨盘替换。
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

    /** 优先使用服务器返回的修改时间，缺失时使用本地库时间。 */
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

    /** 仅持久化服务端提供的非空时间。 */
    private static void writeLastModified(Path target, String lastModified) throws IOException {
        // 响应没带 Last-Modified 时不写空文件，下次仍可用 mtime。
        if (lastModified == null || lastModified.isBlank()) {
            return;
        }
        Files.writeString(lastModifiedFile(target), lastModified.strip(), StandardCharsets.UTF_8);
    }

    /** 时间标记与国家库使用同一目录。 */
    private static Path lastModifiedFile(Path target) {
        return Path.of(target.toString() + ".last-modified");
    }
}
