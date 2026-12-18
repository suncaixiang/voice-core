package com.voice.user.manager;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * GeoLite2 压缩包的校验、解压和原子替换。解压走系统 tar，不另加依赖。
 *
 * @author scx
 */
final class CountryDatabaseFiles {
    private CountryDatabaseFiles() {
    }

    /**
     * 从官方 sha256 文本里取出 64 位十六进制摘要。
     *
     * @param body 校验文件内容
     * @return 小写摘要
     * @throws IOException 格式不对
     */
    static String parseSha256(String body) throws IOException {
        // 空文件没有摘要可比，不能当成校验通过。
        if (body == null || body.isBlank()) {
            throw new IOException("checksum");
        }
        String token = body.strip().split("\\s+")[0];
        // 官方文本第一段必须是 64 位十六进制，后面的文件名不参与比对。
        if (!token.matches("[0-9a-fA-F]{64}")) {
            throw new IOException("checksum");
        }
        return token.toLowerCase(Locale.ROOT);
    }

    /**
     * 计算文件的 SHA-256。
     *
     * @param file 待校验文件
     * @return 小写十六进制摘要
     * @throws IOException 读文件失败
     */
    static String sha256(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            // JDK 必须带 SHA-256。缺了是运行环境坏了，不能当成下载失败去重试。
            throw new IllegalStateException("SHA-256", ex);
        }
        try (InputStream in = Files.newInputStream(file);
             DigestInputStream hashed = new DigestInputStream(in, digest)) {
            hashed.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /**
     * 把输入流写到目标文件，超过上限则失败。
     *
     * @param in 响应体
     * @param dest 目标文件
     * @param maxBytes 最大字节数
     * @throws IOException 读写失败或超过上限
     */
    static void copyLimited(InputStream in, Path dest, long maxBytes) throws IOException {
        try (OutputStream out = Files.newOutputStream(dest)) {
            byte[] buf = new byte[8192];
            long total = 0;
            int n = in.read(buf);
            while (n >= 0) {
                total += n;
                // 超过上限立刻停，避免把异常大的压缩包写满磁盘。
                if (total > maxBytes) {
                    throw new IOException("too large");
                }
                out.write(buf, 0, n);
                n = in.read(buf);
            }
        }
    }

    /**
     * 解出压缩包里唯一的 mmdb。路径必须落在工作目录内。
     *
     * @param archive tar.gz
     * @param work 解压目录
     * @return mmdb 路径
     * @throws IOException 解压失败或没有唯一的 mmdb
     * @throws InterruptedException 等待 tar 时被打断
     */
    static Path extractMmdb(Path archive, Path work) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(
                "tar",
                "-xzf",
                archive.toAbsolutePath().toString(),
                "-C",
                work.toAbsolutePath().toString());
        builder.redirectErrorStream(true);
        Process process = builder.start();
        try (InputStream in = process.getInputStream()) {
            in.transferTo(OutputStream.nullOutputStream());
            if (!process.waitFor(1, TimeUnit.MINUTES)) {
                // 超时的 tar 必须杀掉，否则会占着工作目录。
                process.destroyForcibly();
                throw new IOException("tar timeout");
            }
            if (process.exitValue() != 0) {
                // 非 0 说明包坏了或不是 tar.gz，不能拿半成品去替换正式库。
                throw new IOException("tar");
            }
        } finally {
            process.destroyForcibly();
        }
        Path root = work.toAbsolutePath().normalize();
        List<Path> found;
        try (Stream<Path> stream = Files.walk(root)) {
            found = stream
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".mmdb"))
                    .filter(path -> path.toAbsolutePath().normalize().startsWith(root))
                    .toList();
        }
        if (found.size() != 1) {
            // 0 个或多个 mmdb 都无法确定该用哪一份，不能猜。
            throw new IOException("mmdb");
        }
        return found.getFirst();
    }

    /**
     * 先写同目录临时文件，再 move 覆盖目标，避免查找读到半文件。
     *
     * @param source 解出的 mmdb
     * @param target 配置里的落盘路径
     * @throws IOException 复制或替换失败
     */
    static void replaceAtomically(Path source, Path target) throws IOException {
        Path staged = target.resolveSibling(target.getFileName() + ".tmp");
        Files.copy(source, staged, StandardCopyOption.REPLACE_EXISTING);
        try {
            Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            // 有的文件系统不支持原子移动，退回普通覆盖，避免新库停在临时文件。
            Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * 删除文件或整棵目录。失败忽略。
     *
     * @param root 文件或目录，空则跳过
     */
    static void deleteTree(Path root) {
        // 路径为空或已经不在，清理失败不能影响这次更新的结果。
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> stream = Files.walk(root)) {
            stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 单个文件删不掉就跳过，临时目录下次启动还会再清。
                }
            });
        } catch (IOException ignored) {
            // 目录遍历失败同样忽略，不能把登录挡在清临时文件上。
        }
    }
}
