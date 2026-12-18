package com.voice.user.manager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 校验文本解析、解压和原子替换。
 *
 * @author scx
 */
class CountryDatabaseFilesTest {
    @TempDir
    Path temp;

    @Test
    void parseSha256TakesTheFirstToken() throws Exception {
        assertEquals("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                CountryDatabaseFiles.parseSha256(
                        "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF  GeoLite2-Country.tar.gz\n"));
        assertThrows(Exception.class, () -> CountryDatabaseFiles.parseSha256("not-a-hash"));
        assertThrows(Exception.class, () -> CountryDatabaseFiles.parseSha256(" "));
    }

    @Test
    void extractAndReplaceWritesTheMmdb() throws Exception {
        Path packed = GeoLiteTestArchives.pack(temp, "country-bytes");
        Path work = Files.createTempDirectory(temp, "unpack-");
        Path extracted = CountryDatabaseFiles.extractMmdb(packed, work);
        Path target = temp.resolve("GeoLite2-Country.mmdb");
        Files.writeString(target, "old");
        CountryDatabaseFiles.replaceAtomically(extracted, target);
        assertEquals("country-bytes", Files.readString(target));
        assertFalse(Files.exists(target.resolveSibling("GeoLite2-Country.mmdb.tmp")));
        assertTrue(CountryDatabaseFiles.sha256(packed).matches("[0-9a-f]{64}"));
    }
}
