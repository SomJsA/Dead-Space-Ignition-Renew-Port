package com.hleig.xbox360;

import android.content.Context;
import java.io.File;

public final class GameDataLocator {
    static final String TITLE_ROOT = "x360rs_verified/58410A7B";

    private GameDataLocator() {}

    public static File find(Context context) {
        File imported = new File(GameDataPackage.root(context), TITLE_ROOT);
        if (GameDataPackage.isInstalled(context) || GameDataPackage.hasBundledAsset(context)) {
            return imported;
        }
        File externalBase = context.getExternalFilesDir(null);
        File externalRoot = externalBase == null
                ? null
                : new File(externalBase, TITLE_ROOT);
        if (externalRoot != null && hasTitleExecutable(externalRoot)) {
            return externalRoot;
        }
        return new File(context.getFilesDir(), TITLE_ROOT);
    }

    static boolean isReady(Context context) {
        if (GameDataPackage.hasBundledAsset(context)) {
            return GameDataPackage.isInstalled(context);
        }
        return hasTitleExecutable(find(context));
    }

    public static boolean hasTitleExecutable(File root) {
        return root.isDirectory() && new File(root, "default.xex").isFile();
    }
}
