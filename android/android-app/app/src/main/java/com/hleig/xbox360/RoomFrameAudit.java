package com.hleig.xbox360;

import java.io.File;
import java.util.UUID;

/** Claims a one-shot, app-private frame capture for an internal room session. */
public final class RoomFrameAudit {
    static final String REQUEST = "room-audit.next";
    static final String DIRECTORY = "room-audit";

    private RoomFrameAudit() {}

    public static File claim(File files, boolean enabled) {
        if (!enabled) return null;
        File request = new File(files, REQUEST);
        if (!request.isFile()) return null;
        File directory = new File(files, DIRECTORY);
        if ((!directory.isDirectory() && !directory.mkdir()) || !request.delete()) return null;
        return new File(directory, UUID.randomUUID() + ".txt");
    }
}
