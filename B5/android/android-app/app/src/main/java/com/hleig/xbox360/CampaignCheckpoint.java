package com.hleig.xbox360;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

public final class CampaignCheckpoint {
    private static final String ROOT_EXTRA = "hleig.story_profile";
    private static final String ENDING_EXTRA = "hleig.story_ending";
    public static final String NODE_EXTRA = "hleig.story_node";
    public static final String EVENT_EXTRA = "hleig.story_event";
    public static final String STORY_START_EXTRA = "hleig.story_start_ms";
    public static final int LOAD_LIMIT_MS = 20_000;
    private static final String PROFILE = UserDataPaths.DEFAULT_PROFILE_XUID + "/" + UserDataPaths.TITLE_ID + "/";
    private static final String PAYLOAD_PATH = "00000001/SaveGame/vt3_save.bin";
    private static final String HEADER_PATH = "Headers/00000001/SaveGame.header";

    private CampaignCheckpoint() {}

    public static final class Target {
        public final String node;
        public final String event;
        public final long startedAt;

        public Target(String node, String event) {
            this(node, event, SystemClock.elapsedRealtime());
        }

        Target(String node, String event, long startedAt) {
            this.node = node;
            this.event = event;
            this.startedAt = startedAt;
        }
    }

    public static int remainingLoadMs(long startedAt) {
        long elapsed = Math.max(0, SystemClock.elapsedRealtime() - startedAt);
        return (int) Math.max(0, LOAD_LIMIT_MS - elapsed);
    }

    static Map<String, JSONObject> readTree(Context context) throws IOException, JSONException {
        Map<String, JSONObject> nodes = new LinkedHashMap<>();
        JSONArray tree = new JSONArray(new String(asset(context, "campaign-tree.json"),
                StandardCharsets.UTF_8));
        for (int i = 0; i < tree.length(); i++) {
            JSONObject node = tree.getJSONObject(i);
            nodes.put(node.getString("node"), node);
        }
        return nodes;
    }

    public static void prepare(Context context, Intent game, String node)
            throws IOException, JSONException {
        Map<String, JSONObject> tree = readTree(context);
        TreeSet<Integer> route = new TreeSet<>(Integer::compareUnsigned);
        if (!tree.containsKey(node) || !addRoute(tree, "11", node, route)) {
            throw new IOException("Unknown checkpoint " + node);
        }
        Seed seed = readCampaignProgress(UserDataPaths.userRoot(context));
        if (seed == null) {
            seed = new Seed(asset(context, "vt3_save.bin"), asset(context, "SaveGame.header"));
        }
        String resume = node.equals("42") ? "41D" : node;
        byte[] save = buildStoryPayload(seed.payload, seed.header, route, key(tree.get(resume)));

        String id = node + "-" + UUID.randomUUID();
        File root = storyProfile(context, id);
        write(root, HEADER_PATH, seed.header);
        write(root, PAYLOAD_PATH, save);
        game.putExtra(ROOT_EXTRA, id);
        game.putExtra(ENDING_EXTRA, node.equals("42"));
    }

    public static void prepare(Context context, Intent game, Target target)
            throws IOException, JSONException {
        prepare(context, game, target.node);
        game.putExtra(NODE_EXTRA, target.node).putExtra(EVENT_EXTRA, target.event)
                .putExtra(STORY_START_EXTRA, target.startedAt);
    }

    // Progress belongs to the active app/profile. Never derive it from the starter,
    // the selected checkpoint or the temporary save of a jump session.
    public static String storyHistoryDirectory(Context context) {
        return new File(context.getFilesDir(), "story-history/" + UserDataPaths.TITLE_ID
                + "/" + UserDataPaths.DEFAULT_PROFILE_XUID).getAbsolutePath();
    }

    public static void configureXboxHistory(Context app, Intent game, boolean online)
            throws ErrnoException, IOException, JSONException {
        Os.unsetenv("HLEIG_XBOX_HISTORY");
        Os.unsetenv("HLEIG_CHECKPOINT_EVENT");
        Os.unsetenv("HLEIG_CHECKPOINT_PRELUDE");
        if (online) return;
        if (!isStoryJump(game)) {
            Os.setenv("HLEIG_XBOX_HISTORY", storyHistoryDirectory(app), true);
            return;
        }
        String node = game.getStringExtra(NODE_EXTRA);
        String event = directEvent(game);
        if (!canReplay(app, new Target(node, event))) throw new IOException("Unseen checkpoint");
        JSONArray events = readTree(app).get(node).getJSONArray("events");
        StringBuilder prelude = new StringBuilder("|");
        for (int index = 0; index < events.length(); ++index) {
            String filename = new File(events.getString(index)).getName().replace('\\', '/');
            filename = filename.substring(filename.lastIndexOf('/') + 1);
            int dot = filename.lastIndexOf('.');
            String label = (dot < 0 ? filename : filename.substring(0, dot)).toLowerCase(java.util.Locale.ROOT);
            if (!label.matches("[a-z0-9_]+")) throw new IOException("Invalid checkpoint");
            if (label.equalsIgnoreCase(event)) break;
            prelude.append(label).append('|');
        }
        if (prelude.length() == 1) prelude.append('|');
        Os.setenv("HLEIG_CHECKPOINT_PRELUDE", prelude.toString(), true);
        Os.setenv("HLEIG_CHECKPOINT_EVENT", event, true);
    }

    static void recordXboxMovie(Activity owner, String name) {
        if (!(owner instanceof DeadSpaceIgnitionActivity) || isStoryJump(owner.getIntent())
                || !storyHistoryDirectory(owner).equals(Os.getenv("HLEIG_XBOX_HISTORY"))) return;
        String key = name.toLowerCase(java.util.Locale.ROOT);
        if (!key.matches("comic[a-z0-9_]+[.]mp4")) return;
        key = key.substring(0, key.length() - 4);
        File directory = new File(storyHistoryDirectory(owner));
        try {
            Files.createDirectories(directory.toPath());
            File marker = new File(directory, key + ".seen");
            if (marker.exists()) return;
            File temp = File.createTempFile("movie", ".recording", directory);
            try {
                Files.write(temp.toPath(), key.getBytes(StandardCharsets.US_ASCII));
                Files.move(temp.toPath(), marker.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temp.toPath());
            }
        } catch (IOException | SecurityException unavailable) {
            android.util.Log.w("HLEIG", "Could not save movie history");
        }
    }

    private static boolean isChoice(String node, String event) {
        return ("15".equals(node) && "choice-15".equals(event))
                || ("2A5".equals(node) && "choice-2a5".equals(event))
                || ("2B4".equals(node) && "choice-2b4".equals(event));
    }

    static boolean storySeen(Context context, String event) {
        if (event == null || event.isEmpty() || event.length() > 96) return false;
        String key = event.toLowerCase(java.util.Locale.ROOT);
        if (!key.matches("[a-z0-9_-]+")) return false;
        try {
            File marker = new File(storyHistoryDirectory(context), key + ".seen");
            if (marker.length() != key.length() || !marker.isFile()
                    || Files.isSymbolicLink(marker.toPath())) return false;
            return Arrays.equals(key.getBytes(StandardCharsets.US_ASCII), Files.readAllBytes(marker.toPath()));
        } catch (IOException | SecurityException ignored) {
            return false;
        }
    }

    // A real event must also be paired with the exact node in this build.
    // This protects both warm reload and the cold launcher hand-off.
    public static boolean canReplay(Context context, Target target) {
        if (target == null || target.node == null || !storySeen(context, target.event)) return false;
        try {
            JSONArray chapters = new JSONObject(new String(asset(context, "campaign-canvas.json"),
                    StandardCharsets.UTF_8)).getJSONArray("chapters");
            for (int i = 0; i < chapters.length(); ++i) {
                JSONArray nodes = chapters.getJSONObject(i).getJSONArray("nodes");
                for (int j = 0; j < nodes.length(); ++j) {
                    JSONObject node = nodes.getJSONObject(j);
                    if (!target.node.equals(node.getString("id"))) continue;
                    JSONArray cards = node.getJSONArray("cards");
                    for (int k = 0; k < cards.length(); ++k) {
                        JSONObject card = cards.getJSONObject(k);
                        if (!target.event.equals(card.getString("label"))) continue;
                        return "choice".equals(card.getString("kind"))
                                ? isChoice(target.node, target.event)
                                : target.event.matches("(Comic|Hack_)[A-Za-z0-9_]+");
                    }
                    return false;
                }
            }
        } catch (IOException | JSONException | SecurityException ignored) {
            return false;
        }
        return false;
    }

    public static final class UnseenStory extends IOException {
        private static final long serialVersionUID = 1L;
        UnseenStory() { super("Story event has no matching viewing record."); }
    }

    public static void prepareReplay(Context context, Intent game, Target target)
            throws IOException, JSONException {
        if (!canReplay(context, target)) throw new UnseenStory();
        prepare(context, game, target);
    }

    public static String directEvent(Intent game) {
        String event = game.getStringExtra(EVENT_EXTRA);
        if (!isStoryJump(game) || event == null) return "";
        String node = game.getStringExtra(NODE_EXTRA);
        return isChoice(node, event) || event.matches("(Comic|Hack_)[A-Za-z0-9_]+") ? event : "";
    }

    public static File userRoot(Context context, Intent intent) {
        String id = intent.getStringExtra(ROOT_EXTRA);
        return id == null ? UserDataPaths.prepareUserRoot(context) : storyProfile(context, id);
    }

    public static boolean isStoryJump(Intent intent) {
        return intent.hasExtra(ROOT_EXTRA);
    }

    public static void configureEnding(Intent intent) throws ErrnoException {
        if (isStoryJump(intent) && intent.getBooleanExtra(ENDING_EXTRA, false)) {
            Os.setenv("HLEIG_CAMPAIGN_PLAY_ENDING", "1", true);
        } else {
            Os.unsetenv("HLEIG_CAMPAIGN_PLAY_ENDING");
        }
    }

    private static boolean addRoute(Map<String, JSONObject> tree, String current,
            String target, TreeSet<Integer> route) throws JSONException {
        JSONObject item = tree.get(current);
        if (target.equals(current)) {
            route.add(key(item));
            return true;
        }
        JSONArray next = item.getJSONArray("next");
        for (int i = 0; i < next.length(); i++) {
            if (addRoute(tree, next.getString(i), target, route)) {
                route.add(key(item));
                return true;
            }
        }
        return false;
    }

    private static int key(JSONObject node) throws JSONException {
        return Integer.parseUnsignedInt(node.getString("key"), 16);
    }

    private static final class Seed {
        final byte[] payload;
        final byte[] header;

        Seed(byte[] payload, byte[] header) {
            this.payload = payload;
            this.header = header;
        }
    }

    private static Seed readCampaignProgress(File userRoot) {
        File payload = new File(userRoot, PROFILE + PAYLOAD_PATH);
        File header = new File(userRoot, PROFILE + HEADER_PATH);
        if (payload.length() != 2048 || header.length() != 328) return null;

        try {
            byte[] savedPayload = Files.readAllBytes(payload.toPath());
            byte[] savedHeader = Files.readAllBytes(header.toPath());
            // The original engine can save while the assistant is open. Use a stable pair.
            if (validSeed(savedPayload, savedHeader)
                    && Arrays.equals(savedPayload, Files.readAllBytes(payload.toPath()))
                    && Arrays.equals(savedHeader, Files.readAllBytes(header.toPath()))) {
                return new Seed(savedPayload, savedHeader);
            }
        } catch (IOException ignored) {
            // The package starter permits a jump if local progress is unavailable.
        }
        return null;
    }

    static byte[] buildStoryPayload(byte[] seed, byte[] header, TreeSet<Integer> route, int resume)
            throws IOException {
        if (!validSeed(seed, header)) throw new IOException("The checkpoint save template is invalid.");
        // Branch selection changes the visited routes and resume point. Reuse the saved loadout.
        byte[] save = seed.clone();
        ByteBuffer words = ByteBuffer.wrap(save);
        Arrays.fill(save, 0x1c, 0x1a0, (byte) 0);
        words.position(0x1c);
        for (int key : route) words.putInt(key);
        words.putInt(0x1ec, resume);
        words.putInt(0, checksum(words));
        return save;
    }

    private static boolean validSeed(byte[] save, byte[] header) {
        if (save.length != 2048 || header.length != 328) return false;
        ByteBuffer words = ByteBuffer.wrap(save);
        return words.getInt(4) == 19 && words.getInt(12) == 500 && words.getInt(0) == checksum(words);
    }

    private static int checksum(ByteBuffer save) {
        int sum = 0;
        for (int offset = 4; offset < 516; offset += 4) sum += save.getInt(offset);
        return sum;
    }

    private static File storyProfile(Context context, String id) {
        if (!id.matches("[0-9A-Za-z]+-[0-9a-f-]{36}")) {
            throw new IllegalArgumentException("Invalid story profile");
        }
        return new File(context.getFilesDir(), "story-sessions/" + id);
    }

    private static void write(File root, String relative, byte[] contents) throws IOException {
        File file = new File(root, PROFILE + relative);
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(), contents);
    }

    private static byte[] asset(Context context, String name) throws IOException {
        try (InputStream source = context.getAssets().open("campaign-navigation/" + name)) {
            java.io.ByteArrayOutputStream contents = new java.io.ByteArrayOutputStream();
            byte[] block = new byte[4096];
            int length;
            while ((length = source.read(block)) != -1) contents.write(block, 0, length);
            return contents.toByteArray();
        }
    }
}
