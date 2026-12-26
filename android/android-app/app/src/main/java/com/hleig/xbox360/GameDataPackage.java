package com.hleig.xbox360;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Imports the portable data ZIP without exposing the app's save directory to it. */
public final class GameDataPackage {
    static final String ASSET_NAME = "hleig-data.zip";
    private static final String ROOT = "xbox360-preview-data-zh-cn-v3";
    private static final String MARKER = "hleig-zh-cn-v3";
    private static final String FRANCO_ROOT = "Franco";
    private static final String FRANCO_MARKER = "Franco.marker";
    private static final String FRANCO_FORMAT = "HLEIG-FRANCO-DATA-1";
    private static final String FRANCO_MANIFEST = "Franco.SHA256";
    private static final String FRANCO_MANIFEST_HASH =
            "3d8542a6ffe9174f90a8f8c4996003914a7cb7533394a9b87f38e18f31217a39";
    private static final String[] FRANCO_STARTUP_FILES = {
        FRANCO_MANIFEST,
        GameDataLocator.TITLE_ROOT + "/default.xex",
        GameDataLocator.TITLE_ROOT + "/scripts/FrontEndScripts.sbn",
        GameDataLocator.TITLE_ROOT + "/Resource/SumoTool/Frontend_EN.stz",
        GameDataLocator.TITLE_ROOT + "/Resource/Audio.xpac",
        GameDataLocator.TITLE_ROOT + "/SoftwareHack/Hack_1_1.hack",
        GameDataLocator.TITLE_ROOT + "/Resource/Movies/Comic1_1.bik",
        GameDataLocator.TITLE_ROOT + "/Resource/Movies/TRMANUAL1.bik",
        "host_movies_theora/blood.ogv",
        "host_movies_theora/eahd.ogv",
        "host_movies_theora/comic1_1.ogv",
        "host_movies_theora/trmanual1.ogv",
    };
    private static final long MAX_BYTES = 3L * 1024 * 1024 * 1024;
    private static final long MAX_CAMPAIGN_BYTES = 6L * 1024 * 1024 * 1024;
    private static final int MAX_ENTRIES = 4096;
    private static final String SAVE = "B13EBABEBABEBABE/58410A7B/00000001/SaveGame/vt3_save.bin";
    private static final String HEADER = "B13EBABEBABEBABE/58410A7B/Headers/00000001/SaveGame.header";

    private GameDataPackage() {}

    public static File root(Context context) {
        File franco = francoRoot(context);
        if (isFrancoData(franco)) return franco;
        File localized = new File(context.getFilesDir(), ROOT);
        if (hasLocalizedTitle(localized, MARKER) || hasBundledAsset(context)) {
            return localized;
        }
        for (String revision : new String[] { "v2", "v1" }) {
            String marker = "hleig-zh-cn-" + revision;
            File previousChinese = new File(context.getFilesDir(), "xbox360-preview-data-zh-cn-" + revision);
            if (hasLocalizedTitle(previousChinese, marker)) {
                return previousChinese;
            }
        }
        File legacy = new File(context.getFilesDir(), "xbox360-preview-data-v1");
        if (hasTitle(legacy)) return legacy;
        File campaign = campaignRoot(context);
        return isCampaignData(campaign) ? campaign : localized;
    }

    public static boolean isInstalled(Context context) {
        File imported = root(context);
        return ROOT.equals(imported.getName()) ? hasLocalizedTitle(imported, MARKER) : hasTitle(imported);
    }

    private static boolean hasTitle(File packageRoot) {
        return GameDataLocator.hasTitleExecutable(new File(packageRoot, GameDataLocator.TITLE_ROOT));
    }

    private static boolean hasLocalizedTitle(File packageRoot, String marker) {
        return hasTitle(packageRoot) && new File(packageRoot, GameDataLocator.TITLE_ROOT + "/" + marker).isFile();
    }

    public static synchronized void seedNewProfile(Context context) throws IOException {
        File user = UserDataPaths.userRoot(context);
        File data = root(context);
        if (FRANCO_ROOT.equals(data.getName())) return;
        File seed = new File(data, "checkpoint");
        if (user.exists() || !isInstalled(context)
                || new File(seed, SAVE).length() != 2048 || new File(seed, HEADER).length() != 328) {
            return;
        }
        File stage = new File(context.getFilesDir(), ".preview-profile-staging");
        deleteTree(stage);
        Files.createDirectory(stage.toPath());
        try {
            for (String path : new String[] { SAVE, HEADER }) {
                File target = new File(stage, path);
                Files.createDirectories(target.getParentFile().toPath());
                Files.copy(new File(seed, path).toPath(), target.toPath());
            }
            if (!user.exists()) {
                Files.move(stage.toPath(), user.toPath(), StandardCopyOption.ATOMIC_MOVE);
            }
        } finally {
            deleteTree(stage);
        }
    }

    static boolean hasBundledAsset(Context context) {
        try {
            String[] files = context.getAssets().list("");
            return files != null && java.util.Arrays.asList(files).contains(ASSET_NAME);
        } catch (IOException missing) {
            return false;
        }
    }

    static synchronized void install(Context context, InputStream source) throws IOException {
        File target = new File(context.getFilesDir(), ROOT);
        if (hasLocalizedTitle(target, MARKER)) {
            return;
        }
        File stage = new File(context.getFilesDir(), "." + ROOT + "-staging");
        deleteTree(stage);
        Files.createDirectory(stage.toPath());
        try {
            unpack(source, stage, null, MAX_BYTES);
            if (!hasLocalizedTitle(stage, MARKER)
                    || !new File(stage, GameDataLocator.TITLE_ROOT
                            + "/Resource/SumoTool/Frontend_EN.stz").isFile()
                    || !new File(stage, GameDataLocator.TITLE_ROOT
                            + "/scripts/FrontEndScripts.sbn").isFile()) {
                throw new IOException("Missing Xbox 360 title files");
            }
            Files.move(stage.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            deleteTree(stage);
        }
    }

    private static File campaignRoot(Context context) {
        return new File(context.getFilesDir(), "xbox360-campaign-data");
    }

    private static File francoRoot(Context context) {
        return new File(context.getNoBackupFilesDir(), FRANCO_ROOT);
    }

    public static boolean hasFrancoData(Context context) {
        return isFrancoData(francoRoot(context));
    }

    public static File campaignTitle(Context context) {
        File franco = francoRoot(context);
        if (isFrancoData(franco)) return new File(franco, GameDataLocator.TITLE_ROOT);
        File imported = campaignRoot(context);
        if (isCampaignData(imported)) return new File(imported, GameDataLocator.TITLE_ROOT);
        File existing = GameDataLocator.find(context);
        File existingData = existing.getParentFile().getParentFile();
        return isCampaignData(existingData) ? existing : new File(imported, GameDataLocator.TITLE_ROOT);
    }

    private static boolean isCampaignData(File root) {
        File title = new File(root, GameDataLocator.TITLE_ROOT);
        return GameDataLocator.hasTitleExecutable(title)
                && new File(title, "scripts/FrontEndScripts.sbn").isFile()
                && new File(title, "Resource/SumoTool/Frontend_EN.stz").isFile()
                && new File(root, "host_movies_theora/blood.ogv").isFile()
                && new File(root, "host_movies_theora/eahd.ogv").isFile();
    }

    private static boolean isFrancoData(File root) {
        File marker = new File(root, FRANCO_MARKER);
        if (marker.length() != FRANCO_FORMAT.length() + 1) return false;
        for (String relative : FRANCO_STARTUP_FILES) {
            File file = new File(root, relative);
            if (!file.isFile() || file.length() <= 0) return false;
        }
        try {
            return (FRANCO_FORMAT + "\n").equals(
                    new String(Files.readAllBytes(marker.toPath()), StandardCharsets.US_ASCII));
        } catch (IOException unreadable) {
            return false;
        }
    }

    public static synchronized void installCampaign(Context context, InputStream source)
            throws IOException {
        File franco = francoRoot(context);
        if (isFrancoData(franco)) return;
        File stage = new File(context.getNoBackupFilesDir(), ".campaign-import-staging");
        deleteTree(stage);
        // Remove an interrupted import by the previous launcher as well.
        deleteTree(new File(context.getFilesDir(), ".xbox360-campaign-data-staging"));
        Files.createDirectory(stage.toPath());
        try {
            Map<String, String> checksums = new HashMap<>();
            unpack(source, stage, checksums, MAX_CAMPAIGN_BYTES);
            File target = campaignRoot(context);
            if (new File(stage, FRANCO_MARKER).exists()) {
                if (!isFrancoData(stage)) throw new IOException("Invalid Franco.marker game data.");
                verifyFrancoManifest(context, stage, checksums);
                publishVerifiedFranco(stage.toPath(), franco.toPath());
                return;
            } else if (!isCampaignData(stage)) {
                throw new IOException("The selected file is missing HLEIG campaign data.");
            } else if (isCampaignData(target)) {
                return;
            }
            Files.move(stage.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            deleteTree(stage);
        }
    }

    private static void publishVerifiedFranco(Path stage, Path target) throws IOException {
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE);
            return;
        }

        // Retain the damaged import separately. The save directory is outside this tree.
        Path recovery = Files.createTempDirectory(target.getParent(), ".franco-recovery-");
        Path backup = recovery.resolve(FRANCO_ROOT);
        boolean archived = false;
        try {
            Files.move(target, backup, StandardCopyOption.ATOMIC_MOVE);
            archived = true;
            Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | SecurityException failure) {
            try {
                if (archived) Files.move(backup, target, StandardCopyOption.ATOMIC_MOVE);
                Files.delete(recovery);
            } catch (IOException | SecurityException recoveryFailure) {
                failure.addSuppressed(recoveryFailure);
            }
            throw failure;
        }
    }

    private static void verifyFrancoManifest(Context context, File stage, Map<String, String> checksums)
            throws IOException {
        checksums.remove(FRANCO_MARKER);
        String manifestHash = checksums.remove(FRANCO_MANIFEST);
        File manifestFile = new File(stage, FRANCO_MANIFEST);
        if (manifestHash == null || manifestFile.length() == 0
                || manifestFile.length() > FrancoDataManifest.MAX_BYTES) {
            throw new IOException("Missing or oversized Franco game data manifest.");
        }
        try (BufferedReader manifest = Files.newBufferedReader(manifestFile.toPath(), StandardCharsets.UTF_8);
             BufferedReader catalog = FRANCO_MANIFEST_HASH.equals(manifestHash) ? null : new BufferedReader(
                     new InputStreamReader(context.getAssets().open(FrancoDataManifest.CATALOG), StandardCharsets.UTF_8))) {
            FrancoDataManifest.verify(manifest, checksums, catalog);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            result.append(Character.forDigit((value & 0xff) >>> 4, 16));
            result.append(Character.forDigit(value & 0xf, 16));
        }
        return result.toString();
    }

    private static void unpack(InputStream source, File stage, Map<String, String> checksums, long byteLimit)
            throws IOException {
        String stagePrefix = stage.getCanonicalPath() + File.separator;
        byte[] buffer = new byte[128 * 1024];
        MessageDigest digest = checksums == null ? null : sha256();
        long totalBytes = 0;
        int count = 0;
        try (ZipInputStream zip = new ZipInputStream(source)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; zip.closeEntry()) {
                if (++count > MAX_ENTRIES) {
                    throw new IOException("Too many data entries");
                }
                String name = entry.getName();
                File target = new File(stage, name).getCanonicalFile();
                if (name.startsWith("/") || name.indexOf('\\') >= 0
                        || !target.getPath().startsWith(stagePrefix)) {
                    throw new IOException("Invalid data path: " + name);
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target.toPath());
                    continue;
                }
                Files.createDirectories(target.getParentFile().toPath());
                try (OutputStream output = Files.newOutputStream(target.toPath(),
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    for (int size; (size = zip.read(buffer)) != -1;) {
                        totalBytes += size;
                        if (totalBytes > byteLimit) {
                            throw new IOException("Data exceeds the extraction limit");
                        }
                        output.write(buffer, 0, size);
                        if (digest != null) digest.update(buffer, 0, size);
                    }
                }
                if (digest != null) checksums.put(name, hex(digest.digest()));
            }
        }
    }

    private static void deleteTree(File root) throws IOException {
        File[] children = root.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        Files.deleteIfExists(root.toPath());
    }
}
