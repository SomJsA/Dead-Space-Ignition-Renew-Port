import com.hleig.xbox360.CampaignMigration;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public final class MigrationTest {
    private static final Path BASE = Path.of("fixtures");
    private static final String XBOX = "org.somjs.hleig.xbox360";
    private static final String GODOT = "org.somjs.hleig.godot";
    private static final String PROFILE = "user/B13EBABEBABEBABE/58410A7B/";
    private static final String PAYLOAD = PROFILE + "00000001/SaveGame/vt3_save.bin";
    private static final String HEADER = PROFILE + "Headers/00000001/SaveGame.header";
    private static final String HISTORY = "story-history/58410A7B/B13EBABEBABEBABE/";
    private static final Set<String> EVENTS = Set.of("comic1_1", "hack_1_1", "choice-15");
    private static int checks = 0;

    private static void check(boolean success) {
        if (!success) throw new AssertionError("Check " + (checks + 1));
        checks++;
    }

    private static Path root(String name) throws IOException {
        return Files.createDirectory(BASE.resolve(name));
    }

    private static void write(Path root, String name, byte[] data) throws IOException {
        Path path = root.resolve(name);
        Files.createDirectories(path.getParent());
        Files.write(path, data);
    }

    private static byte[] payload() {
        byte[] data = new byte[2048];
        ByteBuffer.wrap(data).putInt(0, 19 + 500).putInt(4, 19).putInt(12, 500);
        return data;
    }

    private static byte[] header() {
        byte[] data = new byte[328];
        ByteBuffer.wrap(data).putInt(0, 1).putInt(4, 1);
        return data;
    }

    private static void seed(Path root) throws IOException {
        write(root, PAYLOAD, payload());
        write(root, HEADER, header());
    }

    private static CampaignMigration store(Path root, String app) throws IOException {
        return new CampaignMigration(root, app, EVENTS);
    }

    private static CampaignMigration.Result transfer(CampaignMigration target, byte[] data) throws IOException {
        return target.importArchive(new ByteArrayInputStream(data));
    }

    private static void reject(CampaignMigration store, byte[] bytes, CampaignMigration.Problem reason) throws IOException {
        try {
            transfer(store, bytes);
            throw new AssertionError("Unexpected import");
        } catch (CampaignMigration.Rejected rejected) {
            check(rejected.reason == reason);
        } catch (ZipException e) {
            check(reason == CampaignMigration.Problem.INVALID);
        }
    }

    private static byte[] legacy(byte[] data, byte[] header, String extra) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            zip.putNextEntry(new ZipEntry("vt3_save.bin"));
            zip.write(data);
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("SaveGame.header"));
            zip.write(header);
            zip.closeEntry();
            if (extra != null) {
                zip.putNextEntry(new ZipEntry(extra));
                zip.write(1);
                zip.closeEntry();
            }
        }
        return output.toByteArray();
    }

    private static void testEdition(String app, String other) throws IOException {
        Path beta = root(app + ".beta");
        seed(beta);
        for (String event : EVENTS) write(beta, HISTORY + event + ".seen", event.getBytes());
        write(beta, "credentials", new byte[] {42});
        write(beta, "LAN/Saves/extra", new byte[] {44});
        byte[] bytes = store(beta, app + ".beta").exportArchive();
        Path dest = root(app);
        CampaignMigration official = store(dest, app);
        check(transfer(official, bytes) == CampaignMigration.Result.IMPORTED);
        check(transfer(official, bytes) == CampaignMigration.Result.ALREADY_PRESENT);
        for (String name : List.of(PAYLOAD, HEADER)) check(Files.mismatch(dest.resolve(name), beta.resolve(name)) == -1);
        for (String event : EVENTS) check(Files.mismatch(dest.resolve(HISTORY + event + ".seen"),
                beta.resolve(HISTORY + event + ".seen")) == -1);
        check(!Files.exists(dest.resolve("credentials")) && !Files.exists(dest.resolve("LAN")));
        Path wrong = root(app + "-wrong");
        reject(store(wrong, other), bytes, CampaignMigration.Problem.WRONG_EDITION);
        check(!Files.exists(wrong.resolve("user")));

        byte[] different = payload();
        different[1100] = 44;
        write(dest, PAYLOAD, different);
        reject(official, bytes, CampaignMigration.Problem.CONFLICT);
        check(Arrays.equals(different, Files.readAllBytes(dest.resolve(PAYLOAD))));
        Path partial = root(app + "-partial");
        write(partial, HEADER, header());
        reject(store(partial, app), bytes, CampaignMigration.Problem.INVALID);
        check(!Files.exists(partial.resolve(PAYLOAD)));

        Path recovering = root(app + "-recover");
        seed(recovering);
        write(recovering, ".campaign-migration.pending", bytes);
        CampaignMigration recovery = store(recovering, app);
        recovery.recover();
        check(transfer(recovery, bytes) == CampaignMigration.Result.ALREADY_PRESENT);
        check(!CampaignMigration.recoveryNeeded(recovering));

        Path locked = root(app + "-locked");
        try (CampaignMigration.Lease lease = CampaignMigration.lock(locked)) {
            reject(store(locked, app), bytes, CampaignMigration.Problem.BUSY);
            check(!Files.exists(locked.resolve("user")));
        }
        Path interrupted = root(app + "-interrupted");
        write(interrupted, ".campaign-migration.pending", bytes);
        write(interrupted, PAYLOAD, different);
        write(interrupted, HEADER, header());
        try {
            store(interrupted, app).recover();
            throw new AssertionError("Unexpected recovery");
        } catch (CampaignMigration.Rejected rejected) {
            check(rejected.reason == CampaignMigration.Problem.CONFLICT);
            check(Arrays.equals(different, Files.readAllBytes(interrupted.resolve(PAYLOAD))));
        }
    }

    public static void main(String[] args) throws IOException {
        Files.createDirectory(BASE);
        testEdition(XBOX, GODOT);
        testEdition(GODOT, XBOX);
        byte[] legacy = legacy(payload(), header(), null);
        check(transfer(store(root("legacy"), GODOT), legacy) == CampaignMigration.Result.LEGACY_IMPORTED);
        reject(store(root("legacy-x"), XBOX), legacy, CampaignMigration.Problem.WRONG_EDITION);
        CampaignMigration bad = store(root("bad"), GODOT);
        byte[] badHeader = header();
        badHeader[7] = 3;
        reject(bad, legacy(payload(), badHeader, null), CampaignMigration.Problem.INVALID);
        byte[] badPayload = payload();
        badPayload[4] = 1;
        reject(bad, legacy(badPayload, header(), null), CampaignMigration.Problem.INVALID);
        reject(bad, legacy(payload(), header(), "../outside"), CampaignMigration.Problem.INVALID);
        reject(bad, legacy(payload(), header(), "history/missing.seen"), CampaignMigration.Problem.INVALID);
        reject(bad, legacy(payload(), header(), "credentials"), CampaignMigration.Problem.INVALID);
        reject(bad, Arrays.copyOf(legacy, legacy.length - 8), CampaignMigration.Problem.INVALID);
        reject(bad, new byte[65537], CampaignMigration.Problem.INVALID);
        check(!Files.exists(BASE.resolve("bad/user")));
        System.out.println(checks + " checks passed");
    }
}
