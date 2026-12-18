package com.voice.user.manager;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * 测试用的 GeoLite2 tar.gz。
 *
 * @author scx
 */
final class GeoLiteTestArchives {
    private GeoLiteTestArchives() {
    }

    /**
     * 打一个只含假 mmdb 的 tar.gz。
     *
     * @param root 工作目录
     * @param mmdbBody mmdb 文件内容
     * @return 压缩包路径
     */
    static Path pack(Path root, String mmdbBody) throws IOException, InterruptedException {
        Path content = root.resolve("GeoLite2-Country_20260101");
        Files.createDirectories(content);
        Files.writeString(content.resolve("GeoLite2-Country.mmdb"), mmdbBody);
        Path archive = root.resolve("GeoLite2-Country.tar.gz");
        ProcessBuilder builder = new ProcessBuilder(
                "tar",
                "-czf",
                archive.toAbsolutePath().toString(),
                "-C",
                root.toAbsolutePath().toString(),
                "GeoLite2-Country_20260101");
        builder.redirectErrorStream(true);
        Process process = builder.start();
        try {
            process.getInputStream().transferTo(OutputStream.nullOutputStream());
            if (!process.waitFor(1, TimeUnit.MINUTES) || process.exitValue() != 0) {
                process.destroyForcibly();
                throw new IOException("tar");
            }
        } finally {
            process.destroyForcibly();
        }
        return archive;
    }
}
