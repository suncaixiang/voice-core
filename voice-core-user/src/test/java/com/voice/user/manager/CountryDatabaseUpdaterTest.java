package com.voice.user.manager;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.voice.infrastructure.config.VoiceProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 下载、校验和跳过未更新的国家库。
 *
 * @author scx
 */
class CountryDatabaseUpdaterTest {
    private static final String ACCOUNT = "test-account";
    private static final String LICENSE = "test-license";
    private static final String BASIC = "Basic " + Base64.getEncoder()
            .encodeToString((ACCOUNT + ":" + LICENSE).getBytes(StandardCharsets.UTF_8));
    @TempDir
    Path temp;
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void tuesdayFridayCronUsesGmtPlus3() throws Exception {
        Scheduled scheduled = CountryDatabaseUpdater.class.getMethod("scheduledRefresh").getAnnotation(Scheduled.class);
        assertEquals("0 0 3 * * TUE,FRI", scheduled.cron());
        assertEquals("GMT+3", scheduled.zone());
        Scheduled startup = CountryDatabaseUpdater.class.getMethod("startupRefresh").getAnnotation(Scheduled.class);
        assertEquals(1L, startup.initialDelay());
        assertEquals("P3650D", startup.fixedDelayString());
    }

    @Test
    void missingCredentialsSkipDownload() throws Exception {
        VoiceProperties properties = new VoiceProperties();
        properties.getGeo().setCountryDb(temp.resolve("GeoLite2-Country.mmdb").toString());
        CountryDatabaseUpdater updater = updater(properties, URI.create("http://127.0.0.1:1/download"));
        assertFalse(updater.refresh());
    }

    @Test
    void notModifiedSkipsReplace() throws Exception {
        Path target = temp.resolve("GeoLite2-Country.mmdb");
        Files.writeString(target, "old-db");
        Files.writeString(Path.of(target + ".last-modified"), "Wed, 09 Dec 2026 00:00:00 GMT");
        startServer(exchange -> {
            if ("/download".equals(exchange.getRequestURI().getPath())) {
                if (!authorized(exchange)) {
                    return;
                }
                assertEquals("Wed, 09 Dec 2026 00:00:00 GMT",
                        exchange.getRequestHeaders().getFirst("If-Modified-Since"));
                exchange.sendResponseHeaders(304, -1);
                exchange.close();
                return;
            }
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        CountryDatabaseUpdater updater = updater(geo(target), archiveUri());
        assertFalse(updater.refresh());
        assertEquals("old-db", Files.readString(target));
    }

    @Test
    void downloadFollowsRedirectWithoutForwardingAuth() throws Exception {
        Path packed = GeoLiteTestArchives.pack(temp, "new-db");
        String digest = CountryDatabaseFiles.sha256(packed);
        Path target = temp.resolve("out").resolve("GeoLite2-Country.mmdb");
        AtomicInteger fileAuth = new AtomicInteger();
        startServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("/download".equals(path) || "/checksum".equals(path)) {
                if (!authorized(exchange)) {
                    return;
                }
                String location = "/download".equals(path) ? "/file.tar.gz" : "/file.tar.gz.sha256";
                exchange.getResponseHeaders().add("Location", location);
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
                return;
            }
            if (exchange.getRequestHeaders().getFirst("Authorization") != null) {
                fileAuth.incrementAndGet();
                exchange.sendResponseHeaders(403, -1);
                exchange.close();
                return;
            }
            if ("/file.tar.gz".equals(path)) {
                exchange.getResponseHeaders().add("Last-Modified", "Fri, 11 Dec 2026 00:00:00 GMT");
                write(exchange, Files.readAllBytes(packed));
                return;
            }
            if ("/file.tar.gz.sha256".equals(path)) {
                write(exchange, (digest + "  GeoLite2-Country.tar.gz\n").getBytes(StandardCharsets.UTF_8));
                return;
            }
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        CountryDatabaseUpdater updater = updater(geo(target), archiveUri());
        assertTrue(updater.refresh());
        assertEquals(0, fileAuth.get());
        assertEquals("new-db", Files.readString(target));
        assertEquals("Fri, 11 Dec 2026 00:00:00 GMT",
                Files.readString(Path.of(target + ".last-modified")));
    }

    @Test
    void checksumMismatchKeepsOldFile() throws Exception {
        Path packed = GeoLiteTestArchives.pack(temp, "new-db");
        Path target = temp.resolve("GeoLite2-Country.mmdb");
        Files.writeString(target, "old-db");
        startServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("/download".equals(path) || "/checksum".equals(path)) {
                if (!authorized(exchange)) {
                    return;
                }
                byte[] body = "/download".equals(path)
                        ? Files.readAllBytes(packed)
                        : "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff  x\n"
                                .getBytes(StandardCharsets.UTF_8);
                write(exchange, body);
                return;
            }
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        CountryDatabaseUpdater updater = updater(geo(target), archiveUri());
        assertThrows(IOException.class, updater::refresh);
        assertEquals("old-db", Files.readString(target));
    }

    @Test
    void refreshQuietlyDoesNotThrow() throws Exception {
        startServer(exchange -> {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        CountryDatabaseUpdater updater = updater(geo(temp.resolve("GeoLite2-Country.mmdb")), archiveUri());
        ReflectionTestUtils.setField(updater, "worker", (org.springframework.core.task.TaskExecutor) Runnable::run);
        assertDoesNotThrow(updater::scheduledRefresh);
    }

    private CountryDatabaseUpdater updater(VoiceProperties properties, URI archive) {
        CountryLookup lookup = new CountryLookup();
        ReflectionTestUtils.setField(lookup, "properties", properties);
        lookup.init();
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        CountryDatabaseUpdater updater = new CountryDatabaseUpdater(http, archive, checksumUri(archive));
        ReflectionTestUtils.setField(updater, "properties", properties);
        ReflectionTestUtils.setField(updater, "countries", lookup);
        return updater;
    }

    private VoiceProperties geo(Path countryDb) {
        VoiceProperties properties = new VoiceProperties();
        properties.getGeo().setCountryDb(countryDb.toString());
        properties.getGeo().setAccountId(ACCOUNT);
        properties.getGeo().setLicenseKey(LICENSE);
        return properties;
    }

    private URI archiveUri() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/download");
    }

    private static URI checksumUri(URI archive) {
        return URI.create(archive.toString().replace("/download", "/checksum"));
    }

    private void startServer(ExchangeHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                handler.handle(exchange);
            } catch (Exception ex) {
                try {
                    exchange.sendResponseHeaders(500, -1);
                } catch (IOException ignored) {
                }
                exchange.close();
            }
        });
        server.start();
    }

    private static boolean authorized(HttpExchange exchange) throws IOException {
        if (BASIC.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            return true;
        }
        exchange.sendResponseHeaders(401, -1);
        exchange.close();
        return false;
    }

    private static void write(HttpExchange exchange, byte[] body) throws IOException {
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    @FunctionalInterface
    private interface ExchangeHandler {
        void handle(HttpExchange exchange) throws Exception;
    }

    /** 任务拒绝和任务完成都应释放占位，已排队时不重复提交。 */
    @Test
    void overlappingTriggersUseOneSlot() {
        var updater = updater(new VoiceProperties(), URI.create("http://127.0.0.1:1/download"));
        var queue = new java.util.ArrayDeque<Runnable>();
        ReflectionTestUtils.setField(updater, "worker", (org.springframework.core.task.TaskExecutor) task -> {
            throw new java.util.concurrent.RejectedExecutionException();
        });
        updater.startupRefresh();
        ReflectionTestUtils.setField(updater, "worker", (org.springframework.core.task.TaskExecutor) queue::add);
        updater.scheduledRefresh();
        updater.startupRefresh();
        assertEquals(1, queue.size());
        queue.removeFirst().run();
        updater.scheduledRefresh();
        assertEquals(1, queue.size());
    }

    /** 校验文件超过上限时，下载的两个临时文件都要清理，原库保留。 */
    @Test
    void oversizedChecksumCleansUpBothFiles() throws Exception {
        var target = temp.resolve("GeoLite2-Country.mmdb");
        Files.writeString(target, "old-db");
        startServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            write(exchange, "/checksum".equals(path) ? new byte[513] : new byte[64]);
        });
        var updater = updater(geo(target), archiveUri());
        assertThrows(IOException.class, updater::refresh);
        assertEquals("old-db", Files.readString(target));
        try (var files = Files.list(temp)) {
            assertEquals(java.util.List.of(target), files.toList());
        }
    }
}
