package com.voice.user.manager;

import com.voice.infrastructure.config.VoiceProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 国家库缺失或打不开时查找返回空。
 *
 * @author scx
 */
class CountryLookupTest {
    @TempDir
    Path temp;

    @Test
    void missingFileLeavesLookupEmpty() throws Exception {
        CountryLookup lookup = lookup(temp.resolve("missing.mmdb").toString());
        lookup.init();
        assertNull(lookup.lookup("8.8.8.8"));
        assertNull(lookup.lookup(""));
        assertNull(lookup.lookup("127.0.0.1"));
        lookup.close();
    }

    @Test
    void invalidFileReloadKeepsLookupEmpty() throws Exception {
        Path file = temp.resolve("GeoLite2-Country.mmdb");
        Files.writeString(file, "not-an-mmdb");
        CountryLookup lookup = lookup(file.toString());
        lookup.init();
        assertDoesNotThrow(lookup::reload);
        assertNull(lookup.lookup("1.1.1.1"));
        lookup.close();
    }

    private static CountryLookup lookup(String countryDb) {
        VoiceProperties properties = new VoiceProperties();
        properties.getGeo().setCountryDb(countryDb);
        CountryLookup lookup = new CountryLookup();
        ReflectionTestUtils.setField(lookup, "properties", properties);
        return lookup;
    }
}
