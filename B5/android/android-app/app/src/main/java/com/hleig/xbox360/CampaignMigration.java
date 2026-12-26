package com.hleig.xbox360;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.DirectoryStream;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** A portable campaign only. The user profile and history belong to the same frontend. */
public final class CampaignMigration {
    private static final String PROFILE = "B13EBABEBABEBABE/58410A7B";
    private static final String HISTORY = "story-history/58410A7B/B13EBABEBABEBABE";
    private static final String PAYLOAD = "vt3_save.bin";
    private static final String HEADER = "SaveGame.header";
    private static final String MANIFEST = "migration.txt";
    private static final String JOURNAL = ".campaign-migration.pending";
    private static final int MAX_ARCHIVE = 65536;
    private static final int MAX_MARKERS = 128;
    private static final LinkOption NOFOLLOW = LinkOption.NOFOLLOW_LINKS;
    private static final String BETA_XBOX = "org.somjs.hleig.xbox360.beta";
    private static final String BETA_GODOT = "org.somjs.hleig.godot.beta";

    public enum Result { IMPORTED, ALREADY_PRESENT, LEGACY_IMPORTED }
    public enum Problem { WRONG_EDITION, CONFLICT, INVALID, BUSY }
    public static final class Rejected extends IOException {
        public final Problem reason;
        Rejected(Problem reason) {
            super(reason.name());
            this.reason = reason;
        }
    }

    private final Path files;
    private final Path profile;
    private final Path history;
    private final Path pending;
    private final Set<String> events;
    private final String edition;

    public CampaignMigration(Path files, String appId, Set<String> events) throws IOException {
        this.files = files;
        profile = files.resolve("user").resolve(PROFILE);
        history = files.resolve(HISTORY);
        pending = files.resolve(JOURNAL);
        this.events = events;
        if (appId.equals(BETA_XBOX) || appId.equals("org.somjs.hleig.xbox360")) {
            edition = "xbox";
        } else if (appId.equals(BETA_GODOT) || appId.equals("org.somjs.hleig.godot")) {
            edition = "godot";
        } else {
            throw new Rejected(Problem.WRONG_EDITION);
        }
    }

    // Godot and the Xbox campaign process use the same exclusive lease.
    public static final class Lease implements AutoCloseable {
        private final RandomAccessFile owner;
        private final FileLock lock;
        Lease(RandomAccessFile owner, FileLock lock) {
            this.owner = owner;
            this.lock = lock;
        }
        @Override public void close() throws IOException {
            try {
                lock.release();
            } finally {
                owner.close();
            }
        }
    }

    public static Lease lock(Path files) throws IOException {
        RandomAccessFile owner = new RandomAccessFile(files.resolve(".hleig-campaign.lock").toFile(), "rw");
        try {
            FileLock lock = owner.getChannel().tryLock();
            if (lock != null) return new Lease(owner, lock);
        } catch (OverlappingFileLockException ignored) {
            // Already in use by a launcher task in this process.
        } catch (IOException failure) {
            owner.close();
            throw failure;
        }
        owner.close();
        throw new Rejected(Problem.BUSY);
    }

    private static void validate(byte[] data, byte[] header) throws IOException {
        if (data.length != 2048 || header.length != 328) throw new Rejected(Problem.INVALID);
        ByteBuffer words = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN);
        ByteBuffer metadata = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN);
        if (words.getInt(4) != 19 || words.getInt(12) != 500 ||
                metadata.getInt(0) != 1 || metadata.getInt(4) != 1) {
            throw new Rejected(Problem.INVALID);
        }
        int sum = 0;
        for (int n = 4; n < 516; n += 4) sum += words.getInt(n);
        if (words.getInt(0) != sum) throw new Rejected(Problem.INVALID);
        int previous = 0;
        for (int n = 0x1c; n < 0x1a0; n += 4) {
            int key = words.getInt(n);
            if (key == 0) return;
            if (Integer.compareUnsigned(previous, key) >= 0) break;
            previous = key;
        }
        throw new Rejected(Problem.INVALID);
    }

    private static String sha(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder text = new StringBuilder();
            for (byte next : digest) text.append(Character.forDigit((next >>> 4) & 15, 16))
                    .append(Character.forDigit(next & 15, 16));
            return text.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] manifest(TreeMap<String, byte[]> contents) {
        StringBuilder text = new StringBuilder("HLEIG-CAMPAIGN-1\n58410A7B\n" + edition + "\n");
        contents.forEach((key, value) -> text.append(sha(value)).append(" *").append(key).append('\n'));
        return text.toString().getBytes(StandardCharsets.US_ASCII);
    }

    static byte[] limited(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        byte[] block = new byte[2048];
        int count;
        while ((count = input.read(block)) != -1) {
            if (count == 0 || count + result.size() > limit) throw new Rejected(Problem.INVALID);
            result.write(block, 0, count);
        }
        return result.toByteArray();
    }

    private static byte[] readFile(Path path, int max) throws IOException {
        if (!Files.isRegularFile(path, NOFOLLOW) || Files.size(path) > max) {
            throw new Rejected(Problem.INVALID);
        }
        try (InputStream input = Files.newInputStream(path)) {
            return limited(input, max);
        }
    }

    private String eventKey(String name) throws IOException {
        if (!name.matches("history/[a-z0-9_-]{1,96}\\.seen")) throw new Rejected(Problem.INVALID);
        String key = name.substring(8, name.length() - 5);
        if (!events.contains(key)) throw new Rejected(Problem.INVALID);
        return key;
    }

    private TreeMap<String, byte[]> readHistory() throws IOException {
        TreeMap<String, byte[]> contents = new TreeMap<>();
        if (!Files.exists(history, NOFOLLOW)) return contents;
        if (!Files.isDirectory(history, NOFOLLOW)) throw new Rejected(Problem.CONFLICT);
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(history)) {
            for (Path path : entries) {
                String name = "history/" + path.getFileName();
                if (!name.endsWith(".seen")) continue;
                String key = eventKey(name);
                byte[] data = readFile(path, 96);
                if (!Arrays.equals(data, key.getBytes(StandardCharsets.US_ASCII))) {
                    throw new Rejected(Problem.INVALID);
                }
                contents.put(name, data);
                if (contents.size() > MAX_MARKERS) throw new Rejected(Problem.INVALID);
            }
        }
        return contents;
    }

    private TreeMap<String, byte[]> snapshot() throws IOException {
        TreeMap<String, byte[]> contents = readHistory();
        byte[] data = readFile(profile.resolve("00000001/SaveGame/" + PAYLOAD), 2048);
        byte[] header = readFile(profile.resolve("Headers/00000001/" + HEADER), 328);
        validate(data, header);
        contents.put(PAYLOAD, data);
        contents.put(HEADER, header);
        return contents;
    }

    // The document provider is opened only after the entire snapshot validates.
    public byte[] exportArchive() throws IOException {
        try (Lease ignored = lock(files)) {
            recoverLocked();
            TreeMap<String, byte[]> entries = snapshot();
            entries.put(MANIFEST, manifest(entries));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
                for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
            if (bytes.size() > MAX_ARCHIVE) throw new Rejected(Problem.INVALID);
            return bytes.toByteArray();
        }
    }

    private TreeMap<String, byte[]> decode(Path archive) throws IOException {
        TreeMap<String, byte[]> contents = new TreeMap<>();
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            if (zip.size() > MAX_MARKERS + 3) throw new Rejected(Problem.INVALID);
            Enumeration<? extends ZipEntry> iterator = zip.entries();
            while (iterator.hasMoreElements()) {
                ZipEntry item = iterator.nextElement();
                String name = item.getName();
                int max = name.equals(PAYLOAD) ? 2048 : name.equals(HEADER) ? 328 :
                        name.equals(MANIFEST) ? 24576 : 96;
                if (item.isDirectory() || contents.containsKey(name) || item.getSize() > max
                        || item.getSize() < 0) throw new Rejected(Problem.INVALID);
                String event = max == 96 ? eventKey(name) : null;
                try (InputStream input = zip.getInputStream(item)) {
                    byte[] data = limited(input, max);
                    if (data.length != item.getSize() || (event != null &&
                            !Arrays.equals(data, event.getBytes(StandardCharsets.US_ASCII)))) {
                        throw new Rejected(Problem.INVALID);
                    }
                    contents.put(name, data);
                }
            }
        }
        if (!contents.containsKey(PAYLOAD) || !contents.containsKey(HEADER)) throw new Rejected(Problem.INVALID);
        validate(contents.get(PAYLOAD), contents.get(HEADER));
        byte[] metadata = contents.remove(MANIFEST);
        if (metadata == null) {
            if (!edition.equals("godot") || contents.size() != 2) throw new Rejected(Problem.WRONG_EDITION);
        } else if (!Arrays.equals(metadata, manifest(contents))) {
            String text = new String(metadata, StandardCharsets.US_ASCII);
            if (text.startsWith("HLEIG-CAMPAIGN-1\n58410A7B\n") && !text.startsWith(
                    "HLEIG-CAMPAIGN-1\n58410A7B\n" + edition + "\n")) {
                throw new Rejected(Problem.WRONG_EDITION);
            }
            throw new Rejected(Problem.INVALID);
        } else {
            contents.put(MANIFEST, metadata);
        }
        return contents;
    }

    private static boolean identical(TreeMap<String, byte[]> one, TreeMap<String, byte[]> two) {
        if (!one.keySet().equals(two.keySet())) return false;
        for (String key : one.keySet()) if (!Arrays.equals(one.get(key), two.get(key))) return false;
        return true;
    }

    private static void write(Path path, byte[] data) throws IOException {
        Files.createDirectories(path.getParent());
        try (OutputStream out = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE, StandardOpenOption.SYNC)) {
            out.write(data);
        }
    }

    private static void publish(Path stage, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        if (Files.exists(target, NOFOLLOW)) throw new Rejected(Problem.CONFLICT);
        Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE);
    }

    // Only this operation's private temporary tree is eligible for cleanup.
    private static void removeStage(Path stage) throws IOException {
        if (Files.isDirectory(stage, NOFOLLOW)) {
            try (DirectoryStream<Path> children = Files.newDirectoryStream(stage)) {
                for (Path item : children) removeStage(item);
            }
        }
        Files.deleteIfExists(stage);
    }

    private void commit(TreeMap<String, byte[]> data) throws IOException {
        TreeMap<String, byte[]> markers = new TreeMap<>(data);
        markers.remove(PAYLOAD);
        markers.remove(HEADER);
        boolean hasPair = Files.exists(profile, NOFOLLOW);
        boolean hasHistory = Files.exists(history, NOFOLLOW);
        if (hasPair) {
            TreeMap<String, byte[]> actual = snapshot();
            if (identical(data, actual)) return;
            if (hasHistory || markers.isEmpty()) throw new Rejected(Problem.CONFLICT);
            for (String key : markers.keySet()) actual.put(key, markers.get(key));
            if (!identical(data, actual)) throw new Rejected(Problem.CONFLICT);
        }
        if (hasHistory && !identical(markers, readHistory())) throw new Rejected(Problem.CONFLICT);
        Path stage = Files.createTempDirectory(files, ".campaign-migration-");
        try {
            if (!hasPair) {
                write(stage.resolve("save/00000001/SaveGame/" + PAYLOAD), data.get(PAYLOAD));
                write(stage.resolve("save/Headers/00000001/" + HEADER), data.get(HEADER));
            }
            if (!hasHistory) {
                for (Map.Entry<String, byte[]> item : markers.entrySet()) {
                    write(stage.resolve(item.getKey()), item.getValue());
                }
            }
            if (!hasPair) publish(stage.resolve("save"), profile);
            if (!hasHistory && !markers.isEmpty()) publish(stage.resolve("history"), history);
            if (!identical(data, snapshot())) throw new Rejected(Problem.CONFLICT);
        } finally {
            removeStage(stage);
        }
    }

    private void recoverLocked() throws IOException {
        if (!Files.exists(pending, NOFOLLOW)) return;
        TreeMap<String, byte[]> data = decode(pending);
        data.remove(MANIFEST);
        commit(data);
        Files.delete(pending);
    }

    public void recover() throws IOException {
        try (Lease ignored = lock(files)) {
            recoverLocked();
        }
    }

    public static boolean recoveryNeeded(Path files) {
        return Files.exists(files.resolve(JOURNAL), NOFOLLOW);
    }

    public Result importArchive(InputStream source) throws IOException {
        byte[] raw = limited(source, MAX_ARCHIVE);
        try (Lease ignored = lock(files)) {
            recoverLocked();
            Path stage = Files.createTempDirectory(files, ".campaign-migration-");
            try {
                Path archive = stage.resolve("archive.zip");
                write(archive, raw);
                TreeMap<String, byte[]> data = decode(archive);
                boolean legacy = data.remove(MANIFEST) == null;
                if (Files.exists(profile, NOFOLLOW) || Files.exists(history, NOFOLLOW)) {
                    if (Files.exists(profile, NOFOLLOW) && identical(data, snapshot())) return Result.ALREADY_PRESENT;
                    throw new Rejected(Problem.CONFLICT);
                }
                publish(archive, pending);
                recoverLocked();
                return legacy ? Result.LEGACY_IMPORTED : Result.IMPORTED;
            } finally {
                removeStage(stage);
            }
        }
    }
}
