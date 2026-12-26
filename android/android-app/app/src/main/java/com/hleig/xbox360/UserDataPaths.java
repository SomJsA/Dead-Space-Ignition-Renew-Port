package com.hleig.xbox360;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** App-private ReXGlue user data locations and bounded diagnostics. */
public final class UserDataPaths {
    private static final String TAG = "HLEIG-SAVE";
    private static final int MAX_LOGGED_CHILDREN = 12;

    static final String TITLE_ID = "58410A7B";
    static final String DEFAULT_PROFILE_NAME = "User";
    static final String DEFAULT_PROFILE_XUID = "B13EBABEBABEBABE";
    static final String SAVED_GAME_CONTENT_TYPE = "00000001";

    private UserDataPaths() {}

    static File userRoot(Context context) {
        return new File(context.getFilesDir(), "user");
    }

    static File profileRoot(File userRoot) {
        return new File(userRoot, TITLE_ID + "/profile");
    }

    static File profileSettingsRoot(File userRoot) {
        return new File(profileRoot(userRoot), DEFAULT_PROFILE_NAME);
    }

    static File savedGameContentRoot(File userRoot) {
        return new File(userRoot,
                DEFAULT_PROFILE_XUID + "/" + TITLE_ID + "/" + SAVED_GAME_CONTENT_TYPE);
    }

    static File misplacedGameProfileRoot(File gameRoot) {
        return new File(gameRoot, "profile");
    }

    static boolean hasLocalXblaUnlock(File userRoot) {
        File marker = new File(userRoot, "marketplace/" + TITLE_ID + ".license");
        if (!marker.isFile() || marker.length() > 512) {
            return false;
        }
        // Match the three fields written by ReXGlue's marketplace handler.
        long title = Long.parseLong(TITLE_ID, 16);
        long offer = (title << 32) | 1;
        try {
            List<String> lines = Files.readAllLines(marker.toPath());
            return lines.equals(Arrays.asList(
                    "title_id = " + title, "offer_id = " + offer, "license_mask = 1"))
                    // PC checkpoints use this earlier record for the same marker path.
                    || lines.equals(Arrays.asList("title_id = 1480658555",
                            "offer_id = 6367899951886498305", "license_mask = 1",
                            "source = \"local_xbla_unlock\""));
        } catch (IOException error) {
            return false;
        }
    }

    public static boolean usesInstalledTitleMode(Context context, File userRoot) {
        return GameDataPackage.isInstalled(context) || hasLocalXblaUnlock(userRoot);
    }

    public static File prepareUserRoot(Context context) {
        File root = userRoot(context);
        if (!root.isDirectory() && !root.mkdirs() && !root.isDirectory()) {
            throw new IllegalStateException("Cannot create ReXGlue user root: " + root);
        }
        if (!root.canRead() || !root.canWrite()) {
            throw new IllegalStateException("ReXGlue user root is not readable and writable: " + root);
        }

        File probe = null;
        try {
            probe = File.createTempFile(".hleig-user-root-", ".probe", root);
            Log.i(TAG, "write-probe=ok path=" + root.getAbsolutePath());
        } catch (IOException error) {
            throw new IllegalStateException("ReXGlue user root is not writable: " + root, error);
        } finally {
            if (probe != null && probe.exists() && !probe.delete()) {
                Log.w(TAG, "write-probe cleanup failed path=" + probe.getAbsolutePath());
            }
        }
        return root;
    }

    static void logSnapshot(String phase, Context context, File gameRoot) {
        File root = userRoot(context);
        Log.i(TAG, phase + " user-root " + describe(root));
        Log.i(TAG, phase + " profile-settings " + describe(profileSettingsRoot(root)));
        Log.i(TAG, phase + " saved-games " + describe(savedGameContentRoot(root)));

        File misplaced = misplacedGameProfileRoot(gameRoot);
        if (misplaced.exists()) {
            Log.w(TAG, phase + " misplaced-game-profile " + describe(misplaced));
        }
    }

    private static String describe(File path) {
        File[] children = path.isDirectory() ? path.listFiles() : null;
        long immediateBytes = 0;
        StringBuilder names = new StringBuilder();
        if (children != null) {
            Arrays.sort(children, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
            for (int index = 0; index < children.length; ++index) {
                File child = children[index];
                if (child.isFile()) {
                    immediateBytes += child.length();
                }
                if (index < MAX_LOGGED_CHILDREN) {
                    if (names.length() != 0) {
                        names.append(',');
                    }
                    names.append(child.getName());
                }
            }
        }
        int childCount = children == null ? -1 : children.length;
        if (childCount > MAX_LOGGED_CHILDREN) {
            names.append(",+").append(childCount - MAX_LOGGED_CHILDREN);
        }
        return "path=" + path.getAbsolutePath()
                + " exists=" + path.exists()
                + " directory=" + path.isDirectory()
                + " directChildren=" + childCount
                + " directFileBytes=" + immediateBytes
                + " names=[" + names + "]";
    }
}
