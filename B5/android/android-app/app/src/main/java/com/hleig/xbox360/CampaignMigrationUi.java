package com.hleig.xbox360;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Uses Android's document picker without broad storage or package access. */
public final class CampaignMigrationUi {
    private static final int EXPORT = 918;
    private static final int IMPORT = 919;
    private static final AtomicBoolean running = new AtomicBoolean();

    private CampaignMigrationUi() {}

    private static Set<String> events(Activity screen) throws IOException {
        Set<String> events = new HashSet<>();
        try (InputStream input = screen.getAssets().open("campaign-navigation/campaign-canvas.json")) {
            JSONObject layout = new JSONObject(new String(CampaignMigration.limited(input, 512 * 1024),
                    StandardCharsets.UTF_8));
            JSONArray chapters = layout.getJSONArray("chapters");
            for (int i = 0; i < chapters.length(); i++) {
                JSONArray nodes = chapters.getJSONObject(i).getJSONArray("nodes");
                for (int j = 0; j < nodes.length(); j++) {
                    JSONArray cards = nodes.getJSONObject(j).getJSONArray("cards");
                    for (int k = 0; k < cards.length(); k++) {
                        events.add(cards.getJSONObject(k).getString("label").toLowerCase(Locale.ROOT));
                    }
                }
            }
        } catch (JSONException e) {
            throw new IOException("Invalid campaign catalog", e);
        }
        return events;
    }

    private static CampaignMigration store(Activity screen) throws IOException {
        return new CampaignMigration(screen.getFilesDir().toPath(), screen.getPackageName(), events(screen));
    }

    private static void message(Activity screen, int id) {
        Toast.makeText(screen, id, Toast.LENGTH_LONG).show();
    }

    public static boolean canLaunch(Activity screen) {
        if (running.get()) {
            message(screen, R.string.migration_busy);
            return false;
        }
        if (!CampaignMigration.recoveryNeeded(screen.getFilesDir().toPath())) return true;
        try {
            store(screen).recover();
            return true;
        } catch (IOException | SecurityException failure) {
            message(screen, R.string.migration_pending);
            return false;
        }
    }

    public static void choose(Activity screen) {
        if (!canLaunch(screen)) return;
        String[] actions = {screen.getString(R.string.migration_export), screen.getString(R.string.migration_import)};
        new AlertDialog.Builder(screen).setTitle(R.string.migration_title)
                .setItems(actions, (dialog, index) -> pick(screen, index == 0))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private static void pick(Activity screen, boolean export) {
        Intent intent = new Intent(export ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        if (export) {
            String edition = screen.getPackageName().contains("xbox360") ? "xbox" : "godot";
            intent.putExtra(Intent.EXTRA_TITLE, "somjs-" + edition + "-campaign.zip");
        }
        try {
            screen.startActivityForResult(intent, export ? EXPORT : IMPORT);
        } catch (android.content.ActivityNotFoundException failure) {
            message(screen, R.string.migration_failed);
        }
    }

    public static boolean onResult(Activity screen, int request, int result, Intent data, Runnable refresh) {
        if (request != IMPORT && request != EXPORT) return false;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        Uri document = data.getData();
        if (!"content".equals(document.getScheme())) {
            message(screen, R.string.migration_invalid);
            return true;
        }
        if (request == IMPORT) {
            confirmImport(screen, document, refresh);
        } else {
            run(screen, document, true, refresh);
        }
        return true;
    }

    public static void confirmImport(Activity screen, Uri document, Runnable refresh) {
        if (!"content".equals(document.getScheme())) {
            message(screen, R.string.migration_invalid);
            return;
        }
        new AlertDialog.Builder(screen).setTitle(R.string.migration_import)
                .setMessage(R.string.migration_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> run(screen, document, false, refresh))
                .show();
    }

    private static int transfer(Activity screen, Uri document, boolean export) throws IOException {
        CampaignMigration store = store(screen);
        if (export) {
            byte[] archive = store.exportArchive();
            try (OutputStream output = screen.getContentResolver().openOutputStream(document, "wt")) {
                if (output == null) throw new IOException("Document unavailable");
                output.write(archive);
            }
            return R.string.migration_exported;
        }
        try (InputStream input = screen.getContentResolver().openInputStream(document)) {
            if (input == null) throw new IOException("Document unavailable");
            switch (store.importArchive(input)) {
                case ALREADY_PRESENT: return R.string.migration_duplicate;
                case LEGACY_IMPORTED: return R.string.migration_legacy;
                default: return R.string.migration_imported;
            }
        }
    }

    private static void run(Activity screen, Uri document, boolean export, Runnable refresh) {
        if (!running.compareAndSet(false, true)) {
            message(screen, R.string.migration_busy);
            return;
        }
        new Thread(() -> {
            int status;
            try {
                status = transfer(screen, document, export);
            } catch (CampaignMigration.Rejected rejected) {
                switch (rejected.reason) {
                    case WRONG_EDITION: status = R.string.migration_wrong; break;
                    case CONFLICT: status = R.string.migration_conflict; break;
                    case BUSY: status = R.string.migration_busy; break;
                    default: status = R.string.migration_invalid;
                }
            } catch (IOException | SecurityException failure) {
                status = R.string.migration_failed;
            } finally {
                running.set(false);
            }
            int result = status;
            screen.runOnUiThread(() -> {
                if (!screen.isFinishing() && !screen.isDestroyed()) {
                    refresh.run();
                    message(screen, result);
                }
            });
        }, "campaign-migration").start();
    }
}
