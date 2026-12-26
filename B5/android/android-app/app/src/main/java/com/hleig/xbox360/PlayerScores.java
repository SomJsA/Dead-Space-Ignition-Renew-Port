package com.hleig.xbox360;

import android.content.Context;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * One authenticated leaderboard provider per original runtime process.
 * The JNI peer retains only this lease. It cannot read the stored grant or
 * pick its own endpoint, and it never holds an Activity.
 */
public final class PlayerScores implements AutoCloseable {
    private static final int LIMIT = 256 * 1024;
    private final LeaderboardSettings.Session session;
    private volatile long handle;

    private PlayerScores(LeaderboardSettings.Session session) {
        this.session = session;
    }

    public static PlayerScores open(Context context) {
        try {
            LeaderboardSettings settings = LeaderboardSettings.read(context);
            if (!settings.paired()) return null;
            PlayerScores scores = new PlayerScores(settings.session(context));
            // Called only after the runtime libraries have loaded. Both hosts
            // use the same JNI class, independent of the SDL Activity.
            System.loadLibrary("rexxam");
            scores.handle = scores.openNative();
            return scores.handle != 0 ? scores : null;
        } catch (IOException | GeneralSecurityException | RuntimeException | LinkageError e) {
            // Offline campaign play is always available.
            return null;
        }
    }

    private native long openNative();
    private native void closeNative(long id);

    @Override public synchronized void close() {
        long id = handle;
        handle = 0;
        if (id != 0) closeNative(id);
    }

    // Executed by a guest worker only. Keep bytes in standard UTF-8 across JNI.
    @SuppressWarnings("unused")
    private byte[] exchange(String op, byte[] request) {
        if (handle == 0 || request == null || request.length == 0 || request.length > LIMIT) {
            return null;
        }
        if (!"login".equals(op) && !"write-stats".equals(op)
                && !"flush-stats".equals(op) && !"read-stats".equals(op)) {
            return null;
        }
        try {
            byte[] result = session.post(op, new String(request, StandardCharsets.UTF_8))
                    .getBytes(StandardCharsets.UTF_8);
            return handle != 0 && result.length <= LIMIT ? result : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
