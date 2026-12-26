package com.hleig.xbox360;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Chooses movies that must remain in the guest compositor for now. */
final class HostMoviePolicy {
    private static final Set<String> GUEST_COMPOSITED_BACKGROUNDS =
            Collections.unmodifiableSet(new HashSet<>(
                    Arrays.asList("blood")));

    private HostMoviePolicy() {}

    static boolean requiresGuestCompositing(String movieName) {
        return GUEST_COMPOSITED_BACKGROUNDS.contains(baseName(movieName));
    }

    static String baseName(String movieName) {
        String normalized = movieName.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        if (slash >= 0) {
            normalized = normalized.substring(slash + 1);
        }
        int dot = normalized.lastIndexOf('.');
        if (dot > 0) {
            normalized = normalized.substring(0, dot);
        }
        return normalized.toLowerCase(Locale.ROOT);
    }
}
