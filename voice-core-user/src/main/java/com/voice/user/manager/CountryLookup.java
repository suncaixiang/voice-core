package com.voice.user.manager;

import com.maxmind.geoip2.DatabaseReader;
import com.voice.infrastructure.config.VoiceProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 用离线国家库预填国家。没配置数据库文件时返回空，登录继续。
 *
 * @author scx
 */
@Component
public class CountryLookup {
    private static final Logger log = LoggerFactory.getLogger(CountryLookup.class);
    @Resource
    private VoiceProperties properties;
    /** 查找与替换共用，避免读到正在关闭的 reader。 */
    private final ReadWriteLock lock = new ReentrantReadWriteLock();
    private DatabaseReader reader;

    /**
     * 国家库文件没配或打不开时保持为空，登录不中断，国家留空。
     */
    @PostConstruct
    @SuppressWarnings("PMD.CloseResource")
    public void init() {
        lock.writeLock().lock();
        try {
            this.reader = open(properties.getGeo().getCountryDb());
        } finally {
            lock.writeLock().unlock();
        }
    }

    public String lookup(String ip) {
        lock.readLock().lock();
        try {
            // 库没打开或没有 IP 时不猜国家，登录继续，国家留空。
            if (reader == null || ip == null || ip.isBlank()) {
                return null;
            }
            try {
                InetAddress address = InetAddress.getByName(ip);
                // 本机和内网地址没有公开国家，预填会误导注册。
                if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isSiteLocalAddress()) {
                    return null;
                }
                String code = reader.country(address).getCountry().getIsoCode();
                // 库里没有国家码时按没查到，不把空串写进预填。
                if (code == null || code.isBlank()) {
                    return null;
                }
                // 国家码列只留 8 位，异常长的码截断，避免写入失败挡住登录。
                return code.length() > 8 ? code.substring(0, 8) : code;
            } catch (Exception ex) {
                // 解析或查库失败按没查到，不能把登录变成 500。
                return null;
            }
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * 用磁盘上的新文件打开 reader。打开失败时保留当前库，查找不受影响。
     */
    @SuppressWarnings("PMD.CloseResource")
    public void reload() {
        lock.writeLock().lock();
        try {
            DatabaseReader previous = reader;
            DatabaseReader next = open(properties.getGeo().getCountryDb());
            // 新文件打不开时保留正在用的 reader，查找不受这次替换影响。
            if (next == null) {
                return;
            }
            reader = next;
            closeQuietly(previous);
        } finally {
            lock.writeLock().unlock();
        }
    }

    @PreDestroy
    public void close() {
        lock.writeLock().lock();
        try {
            closeQuietly(reader);
            reader = null;
        } finally {
            lock.writeLock().unlock();
        }
    }

    private static void closeQuietly(DatabaseReader current) {
        // 还没有打开过的库不必关。
        if (current == null) {
            return;
        }
        try {
            current.close();
        } catch (IOException ex) {
            log.warn("country database close failed");
        }
    }

    private static DatabaseReader open(String path) {
        // 没配路径就当功能关闭，登录不中断。
        if (path == null || path.isBlank()) {
            return null;
        }
        Path file = Path.of(path);
        // 文件还没下好时保持空 reader，不能因为缺文件启动失败。
        if (!Files.isRegularFile(file)) {
            log.warn("country database not found: {}", path);
            return null;
        }
        try {
            return new DatabaseReader.Builder(file.toFile()).build();
        } catch (IOException ex) {
            log.warn("country database cannot be opened: {}", path);
            return null;
        }
    }
}
