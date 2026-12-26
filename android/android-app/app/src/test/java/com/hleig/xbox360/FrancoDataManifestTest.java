package com.hleig.xbox360;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

import static org.junit.Assert.assertThrows;

public final class FrancoDataManifestTest {
    private static final String TITLE = "x360rs_verified/58410A7B/default.xex";
    private static final String VIDEO = "host_movies_theora/eahd.ogv";
    private static final String CORE_HASH = "a".repeat(64);
    private static final String MEDIA_HASH = "b".repeat(64);
    private static final String ANOTHER_MEDIA_HASH = "c".repeat(64);
    private static final String RULES = CORE_HASH + "\t" + TITLE + "\nvideo\t" + VIDEO + "\n";

    private static BufferedReader lines(String lines) {
        return new BufferedReader(new StringReader(lines));
    }

    private static String manifest(Map<String, String> actual) {
        StringBuilder text = new StringBuilder();
        actual.forEach((path, digest) -> text.append(digest).append(" *").append(path).append('\n'));
        return text.toString();
    }

    @Test public void acceptsDifferentVerifiedVideoBytesWithTheSameTitle() throws IOException {
        for (String movie : new String[] {MEDIA_HASH, ANOTHER_MEDIA_HASH}) {
            Map<String, String> actual = Map.of(TITLE, CORE_HASH, VIDEO, movie);
            FrancoDataManifest.verify(lines(manifest(actual)), actual, lines(RULES));
        }
    }

    @Test public void rejectsModifiedCoreEvenWhenArchiveManifestMatchesIt() {
        Map<String, String> actual = Map.of(TITLE, ANOTHER_MEDIA_HASH, VIDEO, MEDIA_HASH);
        assertThrows(IOException.class, () -> FrancoDataManifest.verify(lines(manifest(actual)), actual, lines(RULES)));
    }

    @Test public void rejectsUnknownAndMissingArchivePaths() {
        Map<String, String> actual = new HashMap<>(Map.of(TITLE, CORE_HASH, VIDEO, MEDIA_HASH));
        actual.put("user/SaveGame.header", MEDIA_HASH);
        assertThrows(IOException.class, () -> FrancoDataManifest.verify(lines(manifest(actual)), actual, lines(RULES)));
        actual.remove("user/SaveGame.header");
        actual.remove(VIDEO);
        assertThrows(IOException.class, () -> FrancoDataManifest.verify(lines(manifest(actual)), actual, lines(RULES)));
    }

    @Test public void rejectsMalformedDuplicateAndCorruptManifestRows() {
        Map<String, String> actual = Map.of(TITLE, CORE_HASH, VIDEO, MEDIA_HASH);
        for (String bad : new String[] {"broken\n", manifest(actual) + manifest(actual),
                manifest(Map.of(TITLE, CORE_HASH, VIDEO, ANOTHER_MEDIA_HASH))}) {
            assertThrows(IOException.class, () -> FrancoDataManifest.verify(lines(bad), actual, lines(RULES)));
        }
    }
}
