package com.hleig.xbox360;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/** Product launcher and shared settings surface for the Android port. */
public final class LauncherActivity extends Activity {
    private static final String DEBUG_START_ACTION = "com.hleig.xbox360.DEBUG_START";
    private static final String TAG = "HLEIG-DATA";
    private static final int IMPORT_GAME = 901;
    private static volatile boolean importingData;
    private static final int COLOR_BACKGROUND = Color.rgb(12, 17, 20);
    private static final int COLOR_PANEL = Color.rgb(21, 29, 34);
    private static final int COLOR_PANEL_ALT = Color.rgb(30, 40, 46);
    private static final int COLOR_TEXT = Color.rgb(242, 246, 247);
    private static final int COLOR_MUTED = Color.rgb(159, 176, 181);
    private static final int COLOR_ACCENT = Color.rgb(102, 208, 196);
    private static final int COLOR_WARNING = Color.rgb(226, 168, 75);

    private TextView dataStatus;
    private TextView dataPath;
    private Button importGame;
    private final Runnable refreshImportStatus = this::refreshStatus;
    private TextView opacityValue;
    private RoomLobbyDialog roomLobby;
    private boolean openingRoom, foreground;

    @Override
    protected void attachBaseContext(Context base) {
        if (GameDataPackage.hasBundledAsset(base)) {
            LauncherPreferences.usePreviewDefaults(base);
        }
        super.attachBaseContext(AppLocale.wrap(base));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(COLOR_BACKGROUND);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(28), dp(22), dp(28), dp(28));
        scroll.addView(page);
        setContentView(scroll);

        page.addView(buildHeader());

        LinearLayout columns = new LinearLayout(this);
        columns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams columnsLayout =
                new LinearLayout.LayoutParams(-1, -2);
        columnsLayout.topMargin = dp(18);
        page.addView(columns, columnsLayout);

        LinearLayout primary = new LinearLayout(this);
        primary.setOrientation(LinearLayout.VERTICAL);
        columns.addView(primary, new LinearLayout.LayoutParams(0, -2, 0.46f));

        LinearLayout secondary = new LinearLayout(this);
        secondary.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams secondaryLayout =
                new LinearLayout.LayoutParams(0, -2, 0.54f);
        secondaryLayout.leftMargin = dp(18);
        columns.addView(secondary, secondaryLayout);

        primary.addView(buildSystemSection(), sectionLayout(0));
        primary.addView(buildSubtitleSection(), sectionLayout(12));
        primary.addView(buildLanguageSection(), sectionLayout(12));

        secondary.addView(buildStartSection(), sectionLayout(0));
        secondary.addView(buildControlsSection(), sectionLayout(12));
        secondary.addView(buildGraphicsSection(), sectionLayout(12));
        if (getResources().getBoolean(R.bool.has_remote_leaderboard)) {
            Button leaderboard = actionButton(R.string.leaderboard_title, false);
            leaderboard.setOnClickListener(view -> LeaderboardDialog.show(this, () -> {}));
            secondary.addView(leaderboard, sectionLayout(12));
            Button multiplayer = actionButton(R.string.room_title, false);
            multiplayer.setOnClickListener(view -> openRoom());
            secondary.addView(multiplayer, sectionLayout(12));
        }
        Button lan = actionButton(R.string.lan_title, false);
        lan.setOnClickListener(view -> openLanRoom());
        secondary.addView(lan, sectionLayout(12));
        secondary.addView(buildExperimentalSection(), sectionLayout(12));

        TextView footer = text(R.string.launcher_footer, 12, COLOR_MUTED);
        footer.setPadding(0, dp(18), 0, 0);
        page.addView(footer);

        refreshStatus();
        Intent intent = getIntent();
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0
                && DEBUG_START_ACTION.equals(intent.getAction())) {
            intent.setAction(null);
            startGame();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        refreshStatus();
        if (roomLobby != null) {
            roomLobby.setForeground(true);
            roomLobby.gameReturned();
        }
    }

    @Override protected void onStop() {
        super.onStop();
        CampaignAssistant.dismissJumpLoading(this);
    }

    @Override
    protected void onPause() {
        foreground = false;
        if (roomLobby != null) roomLobby.setForeground(false);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (roomLobby != null) roomLobby.close();
        super.onDestroy();
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        boolean compact = screenWidthDp < 600;
        int brandWidthDp = compact
                ? Math.max(88, Math.min(116, screenWidthDp / 3))
                : 148;

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.port_app_icon);
        icon.setContentDescription(getString(R.string.port_app_name));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        header.addView(icon, new LinearLayout.LayoutParams(
                dp(brandWidthDp), dp(brandWidthDp)));

        LinearLayout titleBlock = new LinearLayout(this);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleLayout =
                new LinearLayout.LayoutParams(0, -2, 1.0f);
        titleLayout.leftMargin = dp(compact ? 12 : 18);
        header.addView(titleBlock, titleLayout);

        TextView kicker = text(R.string.launcher_kicker, compact ? 10 : 12, COLOR_ACCENT);
        kicker.setLetterSpacing(0.12f);
        kicker.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleBlock.addView(kicker);

        TextView title = text(R.string.port_app_name, compact ? 26 : 30, COLOR_TEXT);
        title.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        File titleFont = new File(GameDataPackage.root(this), "fonts/mstiffhei-title.ttf");
        if (titleFont.isFile()) {
            try {
                title.setTypeface(Typeface.createFromFile(titleFont));
            } catch (RuntimeException error) {
                android.util.Log.w(TAG, "Cannot load title font", error);
            }
        }
        titleBlock.addView(title);

        TextView subtitle = text(R.string.launcher_subtitle, compact ? 12 : 14, COLOR_MUTED);
        titleBlock.addView(subtitle);
        return header;
    }

    private View buildSystemSection() {
        LinearLayout panel = panel();
        panel.addView(sectionTitle(R.string.launcher_section_system));
        dataStatus = text(0, 14, COLOR_TEXT);
        dataStatus.setPadding(0, dp(8), 0, dp(4));
        panel.addView(dataStatus);

        File root = GameDataLocator.find(this);
        dataPath = text(root.getAbsolutePath(), 11, COLOR_MUTED);
        dataPath.setTextIsSelectable(true);
        panel.addView(dataPath);
        importGame = actionButton(R.string.launcher_import_franco, false);
        importGame.setOnClickListener(view -> {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            picker.setType("*/*");
            startActivityForResult(picker, IMPORT_GAME);
        });
        LinearLayout.LayoutParams importLayout = new LinearLayout.LayoutParams(-1, dp(44));
        importLayout.topMargin = dp(10);
        panel.addView(importGame, importLayout);
        return panel;
    }

    private View buildLanguageSection() {
        LinearLayout panel = panel();
        panel.addView(sectionTitle(R.string.launcher_language_title));
        panel.addView(text(R.string.launcher_language_summary, 12, COLOR_MUTED));

        Spinner spinner = new Spinner(this);
        String[] tags = {
                LauncherPreferences.LANGUAGE_SYSTEM,
                LauncherPreferences.LANGUAGE_CHINESE,
                LauncherPreferences.LANGUAGE_ENGLISH
        };
        String[] labels = {
                getString(R.string.launcher_language_system),
                getString(R.string.launcher_language_chinese),
                getString(R.string.launcher_language_english)
        };
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, labels) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                view.setTextColor(COLOR_TEXT);
                view.setTextSize(15);
                return view;
            }

            @Override
            public View getDropDownView(
                    int position, View convertView, android.view.ViewGroup parent) {
                TextView view = (TextView) super.getDropDownView(position, convertView, parent);
                view.setTextColor(COLOR_TEXT);
                view.setBackgroundColor(COLOR_PANEL_ALT);
                view.setPadding(dp(14), dp(10), dp(14), dp(10));
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setBackground(roundRect(COLOR_PANEL_ALT, COLOR_MUTED, 8));
        spinner.setPadding(dp(10), 0, dp(10), 0);
        String current = LauncherPreferences.languageTag(this);
        for (int i = 0; i < tags.length; ++i) {
            if (tags[i].equals(current)) {
                spinner.setSelection(i);
                break;
            }
        }
        spinner.setOnItemSelectedListener(new SimpleItemSelectedListener() {
            @Override
            public void onItemSelected(
                    android.widget.AdapterView<?> parent, View view, int position, long id) {
                String selected = tags[position];
                if (!selected.equals(LauncherPreferences.languageTag(LauncherActivity.this))) {
                    LauncherPreferences.setLanguageTag(LauncherActivity.this, selected);
                    recreate();
                }
            }
        });
        panel.addView(spinner, new LinearLayout.LayoutParams(-1, dp(48)));

        TextView guestTitle = text(R.string.launcher_guest_text_title, 14, COLOR_TEXT);
        guestTitle.setPadding(0, dp(16), 0, dp(4));
        panel.addView(guestTitle);
        panel.addView(text(R.string.launcher_guest_text_summary, 12, COLOR_MUTED));

        Spinner guestLanguage = new Spinner(this);
        ArrayAdapter<String> guestAdapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, labels) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                view.setTextColor(COLOR_TEXT);
                view.setTextSize(15);
                return view;
            }

            @Override
            public View getDropDownView(
                    int position, View convertView, android.view.ViewGroup parent) {
                TextView view =
                        (TextView) super.getDropDownView(position, convertView, parent);
                view.setTextColor(COLOR_TEXT);
                view.setBackgroundColor(COLOR_PANEL_ALT);
                view.setPadding(dp(14), dp(10), dp(14), dp(10));
                return view;
            }
        };
        guestAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        guestLanguage.setAdapter(guestAdapter);
        guestLanguage.setBackground(roundRect(COLOR_PANEL_ALT, COLOR_MUTED, 8));
        guestLanguage.setPadding(dp(10), 0, dp(10), 0);
        String guestCurrent = LauncherPreferences.guestTextLanguageTag(this);
        for (int i = 0; i < tags.length; ++i) {
            if (tags[i].equals(guestCurrent)) {
                guestLanguage.setSelection(i);
                break;
            }
        }
        guestLanguage.setOnItemSelectedListener(new SimpleItemSelectedListener() {
            @Override
            public void onItemSelected(
                    android.widget.AdapterView<?> parent, View view, int position, long id) {
                LauncherPreferences.setGuestTextLanguageTag(
                        LauncherActivity.this, tags[position]);
            }
        });
        LinearLayout.LayoutParams guestLayout = new LinearLayout.LayoutParams(-1, dp(48));
        guestLayout.topMargin = dp(8);
        panel.addView(guestLanguage, guestLayout);
        return panel;
    }

    private View buildSubtitleSection() {
        LinearLayout panel = panel();
        panel.addView(sectionTitle(R.string.launcher_subtitles_title));
        panel.addView(text(R.string.launcher_subtitles_summary, 12, COLOR_MUTED));

        panel.addView(text(R.string.launcher_subtitles_language, 14, COLOR_TEXT));
        Spinner language = new Spinner(this);
        String[] tags = {
                LauncherPreferences.LANGUAGE_SYSTEM,
                LauncherPreferences.LANGUAGE_CHINESE,
                LauncherPreferences.LANGUAGE_ENGLISH
        };
        String[] labels = {
                getString(R.string.launcher_language_system),
                getString(R.string.launcher_language_chinese),
                getString(R.string.launcher_language_english)
        };
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, labels) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                view.setTextColor(COLOR_TEXT);
                view.setTextSize(15);
                return view;
            }

            @Override
            public View getDropDownView(
                    int position, View convertView, android.view.ViewGroup parent) {
                TextView view = (TextView) super.getDropDownView(position, convertView, parent);
                view.setTextColor(COLOR_TEXT);
                view.setBackgroundColor(COLOR_PANEL_ALT);
                view.setPadding(dp(14), dp(10), dp(14), dp(10));
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        language.setAdapter(adapter);
        language.setBackground(roundRect(COLOR_PANEL_ALT, COLOR_MUTED, 8));
        language.setPadding(dp(10), 0, dp(10), 0);
        String current = LauncherPreferences.subtitleLanguageTag(this);
        for (int i = 0; i < tags.length; ++i) {
            if (tags[i].equals(current)) {
                language.setSelection(i);
                break;
            }
        }
        language.setOnItemSelectedListener(new SimpleItemSelectedListener() {
            @Override
            public void onItemSelected(
                    android.widget.AdapterView<?> parent, View view, int position, long id) {
                LauncherPreferences.setSubtitleLanguageTag(
                        LauncherActivity.this, tags[position]);
            }
        });
        panel.addView(language, new LinearLayout.LayoutParams(-1, dp(48)));

        CheckBox subtitles = checkBox(R.string.launcher_subtitles_enable);
        subtitles.setChecked(LauncherPreferences.subtitlesEnabled(this));
        subtitles.setOnCheckedChangeListener((button, checked) ->
                LauncherPreferences.setSubtitlesEnabled(this, checked));
        panel.addView(subtitles);
        return panel;
    }

    private View buildControlsSection() {
        LinearLayout panel = panel();
        panel.addView(sectionTitle(R.string.launcher_controls_title));
        panel.addView(text(R.string.launcher_controls_summary, 12, COLOR_MUTED));

        LinearLayout valueRow = new LinearLayout(this);
        valueRow.setGravity(Gravity.CENTER_VERTICAL);
        valueRow.addView(text(R.string.launcher_controls_opacity, 14, COLOR_TEXT),
                new LinearLayout.LayoutParams(0, -2, 1.0f));
        opacityValue = text(0, 14, COLOR_ACCENT);
        opacityValue.setGravity(Gravity.END);
        valueRow.addView(opacityValue);
        panel.addView(valueRow);

        SeekBar opacity = new SeekBar(this);
        opacity.setMax(80);
        opacity.setProgress(Math.max(20,
                LauncherPreferences.virtualPadOpacity(this)) - 20);
        opacity.setProgressTintList(ColorStateList.valueOf(COLOR_ACCENT));
        opacity.setThumbTintList(ColorStateList.valueOf(COLOR_ACCENT));
        updateOpacityLabel(opacity.getProgress() + 20);
        opacity.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int percent = progress + 20;
                updateOpacityLabel(percent);
                LauncherPreferences.setVirtualPadOpacity(LauncherActivity.this, percent);
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        panel.addView(opacity);
        ControllerFeedback.addControls(panel, COLOR_TEXT);
        return panel;
    }

    private View buildGraphicsSection() {
        LinearLayout panel = panel();
        panel.addView(sectionTitle(R.string.launcher_graphics_title));
        panel.addView(text(R.string.launcher_graphics_summary, 12, COLOR_MUTED));

        LauncherPreferences.GraphicsMode[] modes = LauncherPreferences.GraphicsMode.values();
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; ++i) {
            labels[i] = getString(modes[i].label);
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        for (LauncherPreferences.GraphicsOption option : LauncherPreferences.GraphicsOption.values()) {
            if (option == LauncherPreferences.GraphicsOption.MOVIE_GPU_YIELD
                    && !getResources().getBoolean(R.bool.has_host_movie_gpu_yield)) {
                continue;
            }
            TextView label = text(option.label, 14, COLOR_TEXT);
            label.setPadding(0, dp(8), 0, 0);
            panel.addView(label);
            Spinner spinner = new Spinner(this);
            spinner.setId(View.generateViewId());
            label.setLabelFor(spinner.getId());
            spinner.setSaveEnabled(false);
            spinner.setAdapter(adapter);
            spinner.setSelection(LauncherPreferences.graphicsMode(this, option).ordinal());
            spinner.setOnItemSelectedListener(new SimpleItemSelectedListener() {
                @Override
                public void onItemSelected(
                        android.widget.AdapterView<?> parent, View view, int position, long id) {
                    LauncherPreferences.setGraphicsMode(LauncherActivity.this, option,
                            modes[position]);
                }
            });
            panel.addView(spinner, new LinearLayout.LayoutParams(-1, dp(48)));
        }
        return panel;
    }

    private View buildExperimentalSection() {
        LinearLayout panel = panel();
        panel.addView(sectionTitle(R.string.launcher_experimental_title));
        panel.addView(text(R.string.launcher_experimental_summary, 12, COLOR_WARNING));
        CheckBox hostMovie = checkBox(R.string.launcher_host_movie_enable);
        hostMovie.setChecked(LauncherPreferences.hostMovieEnabled(this));
        hostMovie.setOnCheckedChangeListener((button, checked) ->
                LauncherPreferences.setHostMovieEnabled(this, checked));
        panel.addView(hostMovie);
        TextView warning = text(R.string.launcher_host_movie_warning, 12, COLOR_MUTED);
        warning.setPadding(0, dp(6), 0, 0);
        panel.addView(warning);
        CheckBox diagnostics = checkBox(R.string.launcher_diagnostics_enable);
        diagnostics.setChecked(LauncherPreferences.diagnosticOverlayEnabled(this));
        diagnostics.setOnCheckedChangeListener((button, checked) ->
                LauncherPreferences.setDiagnosticOverlayEnabled(this, checked));
        panel.addView(diagnostics);
        TextView diagnosticsSummary =
                text(R.string.launcher_diagnostics_summary, 12, COLOR_MUTED);
        diagnosticsSummary.setPadding(dp(34), 0, 0, 0);
        panel.addView(diagnosticsSummary);
        return panel;
    }

    private void openLanRoom() {
        if (openingRoom || roomLobby != null) return;
        if (!GameDataLocator.isReady(this)) {
            if (GameDataPackage.hasBundledAsset(this)) installBundledData();
            else refreshStatus();
            return;
        }
        openingRoom = true;
        Context context = getApplicationContext();
        LanRoomSetup.show(this, selected -> new Thread(() -> {
            try {
                LanRoomSession session = LanRoomSession.open(context, GameDataLocator.find(context), selected, "xbox");
                runOnUiThread(() -> {
                    openingRoom = false;
                    if (isDestroyed() || isFinishing() || !foreground) {
                        session.closeInBackground();
                        return;
                    }
                    roomLobby = new RoomLobbyDialog(this, session.client, this::launchGame, () -> {
                        roomLobby = null;
                        session.closeInBackground();
                    });
                    roomLobby.show();
                });
            } catch (Exception failure) {
                android.util.Log.e(TAG, "Could not start local room transport", failure);
                runOnUiThread(() -> {
                    openingRoom = false;
                    if (!isDestroyed()) Toast.makeText(this, R.string.lan_start_error, Toast.LENGTH_LONG).show();
                });
            }
        }, "lan-room").start(), () -> openingRoom = false);
    }

    private void openRoom() {
        if (openingRoom || roomLobby != null) return;
        if (!LeaderboardSettings.read(this).hasServer()) {
            LeaderboardDialog.show(this, () -> { });
            return;
        }
        if (!GameDataLocator.isReady(this)) {
            if (GameDataPackage.hasBundledAsset(this)) installBundledData();
            else refreshStatus();
            return;
        }
        openingRoom = true;
        Context context = getApplicationContext();
        new Thread(() -> {
            try {
                RoomLobbyClient client = LeaderboardSettings.read(context).roomClient(context);
                runOnUiThread(() -> {
                    openingRoom = false;
                    if (isDestroyed() || isFinishing() || !foreground) return;
                    roomLobby = new RoomLobbyDialog(this, client, this::launchGame, () -> roomLobby = null);
                    roomLobby.show();
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    openingRoom = false;
                    if (!isDestroyed()) Toast.makeText(this, R.string.room_settings_error, Toast.LENGTH_LONG).show();
                });
            }
        }, "room-compatibility").start();
    }

    private void startGame() {
        if (openingRoom) return;
        if (roomLobby != null && roomLobby.engaged()) {
            Toast.makeText(this, R.string.room_leave_first, Toast.LENGTH_SHORT).show();
            return;
        }
        launchGame(null);
    }

    private boolean launchGame(Bundle ticket) {
        return launchGame(ticket, null);
    }

    private boolean launchGame(Bundle ticket, CampaignCheckpoint.Target target) {
        if (!CampaignMigrationUi.canLaunch(this)) return false;
        if (importingData) {
            return false;
        }
        if (!GameDataLocator.isReady(this)) {
            if (GameDataPackage.hasBundledAsset(this)) {
                installBundledData();
                return false;
            }
            refreshStatus();
            return false;
        }
        if (!GameSessionPolicy.canStart(readBatteryPercent(), readBatteryTemperature())) {
            Toast.makeText(this, R.string.launcher_power_safety_blocked, Toast.LENGTH_LONG).show();
            return false;
        }
        Intent game = new Intent(this, DeadSpaceIgnitionActivity.class);
        try {
            if (target != null) CampaignCheckpoint.prepareReplay(this, game, target);
            else if (!LanRoomProfile.isLocalRoom(ticket)) GameDataPackage.seedNewProfile(this);
        } catch (IOException | org.json.JSONException error) {
            android.util.Log.e(TAG, "Cannot seed the preview checkpoint", error);
            Toast.makeText(this, R.string.launcher_import_failed, Toast.LENGTH_LONG).show();
            return false;
        }
        CampaignAssistant.configureLaunch(this, game, ticket == null);
        if (ticket != null) game.putExtra(RoomLobbyClient.EXTRA, ticket);
        startActivityForResult(game, CampaignAssistant.PLAY_REQUEST);
        return true;
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (CampaignMigrationUi.onResult(this, request, result, data, this::refreshStatus)) return;
        if (request == CampaignAssistant.PLAY_REQUEST && result == RESULT_OK) {
            CampaignAssistant.resumeJump(this, data, node -> launchGame(null, node));
        } else if (request == IMPORT_GAME && result == RESULT_OK && data != null
                && data.getData() != null) {
            importData(data.getData());
        }
    }

    private View buildStartSection() {
        LinearLayout panel = panel();
        Button start = actionButton(R.string.launcher_start, true);
        start.setOnClickListener(view -> startGame());
        panel.addView(start, new LinearLayout.LayoutParams(-1, dp(52)));
        panel.addView(CampaignAssistant.setting(this));

        Button migration = actionButton(R.string.migration_title, false);
        migration.setOnClickListener(view -> CampaignMigrationUi.choose(this));
        panel.addView(migration, new LinearLayout.LayoutParams(-1, dp(48)));

        Button rescan = actionButton(R.string.launcher_rescan, false);
        rescan.setOnClickListener(view -> refreshStatus());
        LinearLayout.LayoutParams rescanLayout = new LinearLayout.LayoutParams(-1, dp(44));
        rescanLayout.topMargin = dp(10);
        panel.addView(rescan, rescanLayout);

        Button reset = actionButton(R.string.launcher_reset_settings, false);
        reset.setOnClickListener(view -> {
            LauncherPreferences.reset(this);
            recreate();
        });
        LinearLayout.LayoutParams resetLayout = new LinearLayout.LayoutParams(-1, dp(44));
        resetLayout.topMargin = dp(10);
        panel.addView(reset, resetLayout);
        return panel;
    }

    private void refreshStatus() {
        if (dataStatus == null || isDestroyed()) {
            return;
        }
        dataStatus.removeCallbacks(refreshImportStatus);
        importGame.setEnabled(!importingData && !GameDataPackage.hasFrancoData(this));
        if (importingData) {
            dataStatus.setText(R.string.launcher_import_progress);
            dataStatus.setTextColor(COLOR_ACCENT);
            dataStatus.postDelayed(refreshImportStatus, 500);
            return;
        }
        boolean ready = GameDataLocator.isReady(this);
        if (dataPath != null) {
            dataPath.setText(GameDataLocator.find(this).getAbsolutePath());
        }
        dataStatus.setText(ready ? R.string.launcher_data_ready
                : GameDataPackage.hasBundledAsset(this) ? R.string.launcher_data_bundled
                : R.string.launcher_data_missing);
        dataStatus.setTextColor(ready ? COLOR_ACCENT : COLOR_WARNING);
    }

    private void installBundledData() {
        importData(null);
    }

    private void importData(Uri uri) {
        if (importingData) {
            return;
        }
        importingData = true;
        refreshStatus();
        Context app = getApplicationContext();
        new Thread(() -> {
            boolean installed = false;
            try (InputStream input = uri == null ? app.getAssets().open(GameDataPackage.ASSET_NAME)
                    : app.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException("Could not read the selected file.");
                if (uri == null) GameDataPackage.install(app, input);
                else GameDataPackage.installCampaign(app, input);
                installed = true;
                android.util.Log.i(TAG, "Data package ready");
            } catch (IOException | SecurityException error) {
                android.util.Log.e(TAG, "Data import failed", error);
            } finally {
                importingData = false;
            }
            final boolean success = installed;
            runOnUiThread(() -> {
                if (!isDestroyed()) {
                    refreshStatus();
                    Toast.makeText(this, success ? R.string.launcher_data_ready
                            : R.string.launcher_import_failed, Toast.LENGTH_LONG).show();
                    if (success && uri == null) {
                        recreate();
                    }
                }
            });
        }, "xbox-data-import").start();
    }

    private void updateOpacityLabel(int percent) {
        if (opacityValue != null) {
            opacityValue.setText(percent + "%");
        }
    }

    private int readBatteryPercent() {
        android.content.Intent battery = registerReceiver(
                null,
                new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
        if (battery == null) {
            return -1;
        }
        int level = battery.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
        return level >= 0 && scale > 0 ? level * 100 / scale : -1;
    }

    private int readBatteryTemperature() {
        android.content.Intent battery = registerReceiver(
                null,
                new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
        return battery != null
                ? battery.getIntExtra(
                        android.os.BatteryManager.EXTRA_TEMPERATURE, -1)
                : -1;
    }

    private LinearLayout panel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(16), dp(18), dp(16));
        panel.setBackground(roundRect(COLOR_PANEL, COLOR_PANEL_ALT, 8));
        return panel;
    }

    private TextView sectionTitle(int resource) {
        TextView title = text(resource, 16, COLOR_TEXT);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(5));
        return title;
    }

    private TextView text(int resource, int size, int color) {
        TextView view = new TextView(this);
        if (resource != 0) {
            view.setText(resource);
        }
        return styleText(view, size, color);
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        return styleText(view, size, color);
    }

    private TextView styleText(TextView view, int size, int color) {
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(0.0f, 1.12f);
        return view;
    }

    private CheckBox checkBox(int resource) {
        CheckBox view = new CheckBox(this);
        view.setText(resource);
        view.setTextSize(15);
        view.setTextColor(COLOR_TEXT);
        view.setButtonTintList(ColorStateList.valueOf(COLOR_ACCENT));
        view.setPadding(0, dp(6), 0, dp(4));
        return view;
    }

    private Button actionButton(int resource, boolean primary) {
        Button button = new Button(this);
        button.setText(resource);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setTextColor(primary ? COLOR_BACKGROUND : COLOR_TEXT);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setBackground(roundRect(
                primary ? COLOR_ACCENT : COLOR_PANEL_ALT,
                primary ? COLOR_ACCENT : COLOR_MUTED, 8));
        button.setMinHeight(0);
        button.setMinWidth(0);
        return button;
    }

    private GradientDrawable roundRect(int fill, int stroke, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private LinearLayout.LayoutParams sectionLayout(int topMarginDp) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(topMarginDp);
        return layout;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private abstract static class SimpleItemSelectedListener
            implements android.widget.AdapterView.OnItemSelectedListener {
        @Override
        public void onNothingSelected(android.widget.AdapterView<?> parent) {}
    }
}
