package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Locale;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class SubtitleTrackTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void subtitleNamesUseSpecificToGenericOrderBeforeBareFallback() {
        File movie = new File(temporaryFolder.getRoot(), "EaHd.mp4");

        assertEquals(Arrays.asList(
                        "EaHd.zh-Hant-TW.srt",
                        "EaHd.zh-hant-tw.srt",
                        "EaHd.zh-Hant.srt",
                        "EaHd.zh-hant.srt",
                        "EaHd.zh.srt",
                        "EaHd.srt"),
                SubtitleTrack.subtitleNames(movie, "zh-Hant-TW", "en-US"));
    }

    @Test
    public void genericLanguageTrackWinsBeforeBareMovieTrack() throws Exception {
        File movie = writeSrt("EaHd.mp4", "EaHd.zh.srt", "generic");
        writeSrt("EaHd.mp4", "EaHd.srt", "bare");

        SubtitleTrack track = SubtitleTrack.load(movie, "zh-CN", "en-US");

        assertNotNull(track);
        assertEquals("generic", track.textAt(1000));
    }

    @Test
    public void followSystemUsesCapturedDeviceLocaleInsteadOfAppLocale()
            throws Exception {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.ENGLISH);
            File movie = writeSrt("Movie.mp4", "Movie.zh-CN.srt", "device locale");

            SubtitleTrack track = SubtitleTrack.load(movie, "system", "zh-CN");

            assertNotNull(track);
            assertEquals("device locale", track.textAt(1000));
        } finally {
            Locale.setDefault(previous);
        }
    }

    private File writeSrt(String movieName, String subtitleName, String text)
            throws Exception {
        File movie = new File(temporaryFolder.getRoot(), movieName);
        File subtitle = new File(temporaryFolder.getRoot(), subtitleName);
        String cue = "1\n00:00:00,000 --> 00:00:02,000\n" + text + "\n";
        Files.write(subtitle.toPath(), cue.getBytes(StandardCharsets.UTF_8));
        if (!movie.isFile()) {
            Files.write(movie.toPath(), new byte[0]);
        }
        return movie;
    }
}
