package com.hleig.xbox360;

import android.content.Context;
import android.os.Bundle;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** An independent guest save directory for a local multiplayer session. */
public final class LanRoomProfile {
    private static final String TITLE = "B13EBABEBABEBABE/58410A7B/";
    private static final String ASSETS = "campaign-navigation/";

    private LanRoomProfile() {}

    public static boolean isLocalRoom(Bundle ticket) {
        return ticket != null && ticket.getString("ORIGIN", "").startsWith("http://127.0.0.1:");
    }

    public static synchronized File prepare(Context context) throws IOException {
        File root = new File(context.getFilesDir(), "lan-profile");
        Path title = root.toPath().resolve(TITLE);
        seed(context, title.resolve("Headers/00000001/SaveGame.header"), "SaveGame.header", 328);
        seed(context, title.resolve("00000001/SaveGame/vt3_save.bin"), "vt3_save.bin", 2048);
        return root;
    }

    private static void seed(Context context, Path target, String asset, long expectedSize) throws IOException {
        if (Files.isRegularFile(target) && Files.size(target) == expectedSize) return;

        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), ".lan-seed-", ".tmp");
        try (InputStream input = context.getAssets().open(ASSETS + asset)) {
            long copied = Files.copy(input, temporary, StandardCopyOption.REPLACE_EXISTING);
            if (copied != expectedSize) throw new IOException("Invalid LAN starter profile file: " + asset);
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
