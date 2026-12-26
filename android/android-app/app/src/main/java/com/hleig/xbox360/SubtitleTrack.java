package com.hleig.xbox360;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Minimal external SRT track used by host movie playback. */
final class SubtitleTrack {
    static final String LANGUAGE_SYSTEM = "system";
    private final List<Cue> cues;

    private SubtitleTrack(List<Cue> cues) {
        this.cues = cues;
    }

    static SubtitleTrack load(
            File movie, String preferredLanguage, String deviceLanguageTag) {
        List<String> names = subtitleNames(movie, preferredLanguage, deviceLanguageTag);
        File directory = movie.getParentFile();
        if (directory == null) {
            return null;
        }
        for (String name : names) {
            File file = new File(directory, name);
            if (!file.isFile()) {
                continue;
            }
            try {
                List<Cue> cues = parse(file);
                if (!cues.isEmpty()) {
                    return new SubtitleTrack(cues);
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    String textAt(long positionMs) {
        int low = 0;
        int high = cues.size() - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            Cue cue = cues.get(middle);
            if (positionMs < cue.startMs) {
                high = middle - 1;
            } else if (positionMs > cue.endMs) {
                low = middle + 1;
            } else {
                return cue.text;
            }
        }
        return null;
    }

    static List<String> languageCandidates(
            String preferredLanguage, String deviceLanguageTag) {
        String tag = preferredLanguage;
        if (isUnset(tag)) {
            tag = deviceLanguageTag;
        }
        if (isUnset(tag)) {
            tag = Locale.getDefault().toLanguageTag();
        }
        String normalized = tag.trim().replace('_', '-');
        String canonical = Locale.forLanguageTag(normalized).toLanguageTag();
        if (!canonical.isEmpty() && !"und".equals(canonical)) {
            normalized = canonical;
        }

        String[] parts = normalized.split("-");
        Set<String> tags = new LinkedHashSet<>();
        for (int length = parts.length; length > 0; --length) {
            StringBuilder candidate = new StringBuilder(parts[0]);
            for (int i = 1; i < length; ++i) {
                candidate.append('-').append(parts[i]);
            }
            tags.add(candidate.toString());
        }
        return new ArrayList<>(tags);
    }

    static List<String> subtitleNames(
            File movie, String preferredLanguage, String deviceLanguageTag) {
        String name = movie.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        Set<String> names = new LinkedHashSet<>();
        for (String tag : languageCandidates(preferredLanguage, deviceLanguageTag)) {
            names.add(base + "." + tag + ".srt");
            String lowercase = tag.toLowerCase(Locale.ROOT);
            if (!lowercase.equals(tag)) {
                names.add(base + "." + lowercase + ".srt");
            }
        }
        names.add(base + ".srt");
        return new ArrayList<>(names);
    }

    private static boolean isUnset(String tag) {
        return tag == null
                || tag.trim().isEmpty()
                || LANGUAGE_SYSTEM.equals(tag);
    }

    private static List<Cue> parse(File file) throws Exception {
        List<Cue> cues = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            String pendingTiming = null;
            StringBuilder text = new StringBuilder();
            while ((line = reader.readLine()) != null) {
                line = line.replace("\uFEFF", "").trim();
                if (line.isEmpty()) {
                    addCue(cues, pendingTiming, text);
                    pendingTiming = null;
                    text.setLength(0);
                    continue;
                }
                if (pendingTiming == null && line.contains("-->")) {
                    pendingTiming = line;
                } else if (pendingTiming != null) {
                    if (text.length() > 0) {
                        text.append('\n');
                    }
                    text.append(line);
                }
            }
            addCue(cues, pendingTiming, text);
        }
        return cues;
    }

    private static void addCue(
            List<Cue> cues, String timing, StringBuilder textBuilder) {
        if (timing == null || textBuilder.length() == 0) {
            return;
        }
        String[] parts = timing.split("-->");
        if (parts.length != 2) {
            return;
        }
        long start = parseTimestamp(parts[0].trim());
        long end = parseTimestamp(parts[1].trim());
        if (start < 0 || end <= start) {
            return;
        }
        cues.add(new Cue(start, end, textBuilder.toString()));
    }

    private static long parseTimestamp(String value) {
        String clean = value.replace(',', '.');
        String[] pieces = clean.split(":");
        if (pieces.length != 3) {
            return -1;
        }
        try {
            int hours = Integer.parseInt(pieces[0]);
            int minutes = Integer.parseInt(pieces[1]);
            double seconds = Double.parseDouble(pieces[2]);
            return Math.round(
                    (hours * 3600.0 + minutes * 60.0 + seconds) * 1000.0);
        } catch (NumberFormatException error) {
            return -1;
        }
    }

    private static final class Cue {
        final long startMs;
        final long endMs;
        final String text;

        Cue(long startMs, long endMs, String text) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text;
        }
    }
}
