package com.hleig.xbox360;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import android.content.pm.ActivityInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.RelativeLayout;
import android.widget.Toast;
import org.libsdl.app.SDLActivity;
import org.libsdl.app.SDLControllerManager;

/** SDL3 Activity for the ReXGlue Android title shared object. */
public final class DeadSpaceIgnitionActivity extends SDLActivity implements CampaignAssistant.Ownership {
    @Override
    public void onAssistantChanged(boolean visible) {
        if (physicalPad != null) physicalPad.clear();
        if (virtualInputView != null) virtualInputView.releaseInput();
    }
    private static final String POWER_LOG_TAG = "HLEIG-POWER";
    private static final String SHUTDOWN_WAKE_LOCK_TAG = "HLEIG:shutdown-grace";
    private static final String DEBUG_INPUT_ACTION =
            "com.hleig.xbox360.DEBUG_INPUT";

    private final Handler powerHandler = new Handler(Looper.getMainLooper());
    private final PowerLifecycleStateMachine powerState =
            new PowerLifecycleStateMachine();
    private boolean activityResumed;
    private PhysicalPad physicalPad;
    private boolean nativeInitializationAllowed;
    private CampaignMigration.Lease campaignLease;
    private boolean onlineRoom;
    private boolean hostMovieAttached;
    private boolean batteryReceiverRegistered;
    private boolean debugInputReceiverRegistered;
    private PowerManager.WakeLock shutdownWakeLock;
    private VirtualXInputView virtualInputView;
    private DiagnosticOverlayView diagnosticOverlayView;
    private HardwareCrackOverlayView hardwareCrackOverlayView;
    private PacketAttackShadowOverlayView packetAttackShadowOverlayView;
    private SystemOverridePreviewView systemOverridePreview;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLocale.wrap(base));
    }

    private final Runnable shutdownWhenBackgrounded = () -> {
        releaseShutdownWakeLock();
        if (!activityResumed
                && !isFinishing()
                && powerState.backgroundTimeoutElapsed()) {
            setKeepScreenOn(false);
            Log.w(POWER_LOG_TAG, "Stopping backgrounded emulator to protect battery");
            finishAndRemoveTask();
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) {
                return;
            }
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int temperature = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            int percent = level >= 0 && scale > 0 ? level * 100 / scale : -1;
            if (diagnosticOverlayView != null) {
                diagnosticOverlayView.setPowerStatus(percent, temperature);
            }
            PowerSafetyPolicy.Decision decision =
                    PowerSafetyPolicy.evaluate(percent, temperature);
            if (!decision.isAllowed()) {
                stopForUnsafePower(decision);
            }
        }
    };

    private final BroadcastReceiver debugInputReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!debugInputEnabled() || virtualInputView == null) {
                return;
            }
            int button = debugButtonIndex(intent.getStringExtra("key"));
            if (button < 0) {
                return;
            }
            long holdMs = intent.getLongExtra("hold_ms", 1200);
            virtualInputView.injectButton(button, holdMs);
        }
    };

    private PlayerScores scoreLease;
    private File roomFrameAudit;
    private File lanProfile;

    @Override
    protected boolean shouldLoadNativeLibraries(Bundle state) {
        PowerSafetyPolicy.Decision decision =
                powerState.preflight(getBatteryPercent(), getBatteryTemperature());
        nativeInitializationAllowed = decision.isAllowed();
        if (!nativeInitializationAllowed) {
            rejectAndFinish(decision);
        } else if (getResources().getBoolean(R.bool.has_host_movie_gpu_yield)) {
            configureMovieGpuYield();
        }
        if (nativeInitializationAllowed) {
            try {
                campaignLease = CampaignMigration.lock(getFilesDir().toPath());
                if (CampaignMigration.recoveryNeeded(getFilesDir().toPath())) {
                    throw new java.io.IOException("Pending campaign transfer");
                }
                Bundle roomTicket = getIntent().getBundleExtra(RoomLobbyClient.EXTRA);
                lanProfile = LanRoomProfile.isLocalRoom(roomTicket)
                        ? LanRoomProfile.prepare(this) : null;
                RoomLobbyClient.configureNative(roomTicket);
                CampaignAssistant.configureNative(getIntent());
                onlineRoom = roomTicket != null;
                CampaignCheckpoint.configureXboxHistory(this, getIntent(), onlineRoom);
                getIntent().removeExtra(RoomLobbyClient.EXTRA);
                configureRoomFrameAudit(onlineRoom);
            } catch (java.io.IOException | ErrnoException | org.json.JSONException error) {
                Log.w("HLEIG", "Could not configure the multiplayer session");
                nativeInitializationAllowed = false;
                finish();
            }
        }
        return nativeInitializationAllowed;
    }

    private void configureRoomFrameAudit(boolean hasRoomTicket) {
        roomFrameAudit = null;
        try {
            Os.unsetenv("HLEIG_ROOM_FRAME_AUDIT");
            File audit = RoomFrameAudit.claim(getFilesDir(),
                    BuildConfig.DEBUG && BuildConfig.HLEIG_ROOM_AUDIT && hasRoomTicket);
            if (audit != null) {
                Os.setenv("HLEIG_ROOM_FRAME_AUDIT", audit.getAbsolutePath(), true);
                roomFrameAudit = audit;
                Log.i("HLEIG-ROOM-AUDIT", RoomFrameAudit.DIRECTORY + "/" + audit.getName());
            }
        } catch (ErrnoException error) {
            Log.w("HLEIG-ROOM-AUDIT", "Could not enable the internal frame capture", error);
        }
    }

    @SuppressWarnings("unused") // Called by the room network worker, off the UI thread.
    private byte[] postRoomFrame(String origin, String token, String device, int operation, String payload) {
        try {
            return RoomFrameHttp.post(origin, token, device, operation, payload);
        } catch (java.io.IOException | IllegalArgumentException error) {
            return null;
        }
    }

    private void configureMovieGpuYield() {
        LauncherPreferences.GraphicsMode mode = LauncherPreferences.graphicsMode(
                this, LauncherPreferences.GraphicsOption.MOVIE_GPU_YIELD);
        try {
            Os.setenv("HLEIG_MOVIE_GPU_YIELD_MODE", mode.savedValue, true);
            Log.i("HLEIG-GFX", "movie_gpu_yield requested=" + mode.savedValue);
        } catch (ErrnoException e) {
            Log.w("HLEIG-GFX", "Could not pass the movie GPU policy", e);
        }
    }

    @Override
    protected boolean shouldHonorKeepScreenOnCommand() {
        return activityResumed && powerState.shouldKeepScreenOn();
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!nativeInitializationAllowed) {
            return;
        }
        Log.i("HLEIG", "DeadSpaceIgnitionActivity created");
        if (!onlineRoom && !CampaignCheckpoint.isStoryJump(getIntent())
                && getResources().getBoolean(R.bool.has_remote_leaderboard)) {
            scoreLease = PlayerScores.open(this);
        }
        if (!onlineRoom) CampaignAssistant.attachWithHistory(this, (target, loading) -> false);
        HostMovieBridge.attach(this, (RelativeLayout) mLayout, GameDataPackage.root(this));
        hostMovieAttached = true;
        HostMovieBridge.configure(
                LauncherPreferences.hostMovieEnabled(this),
                LauncherPreferences.subtitlesEnabled(this),
                LauncherPreferences.subtitleLanguageTag(this),
                AppLocale.deviceLanguageTag());
        SDLControllerManager.addVirtualXInput();
        physicalPad = new PhysicalPad(this);
        getSystemService(android.hardware.input.InputManager.class)
                .registerInputDeviceListener(physicalPad, null);
        mLayout.post(() -> {
            HardwareCrackOverlayView hostScene =
                    new HardwareCrackOverlayView(this);
            hardwareCrackOverlayView = hostScene;
            mLayout.addView(hostScene, new RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT,
                    RelativeLayout.LayoutParams.MATCH_PARENT));
            HostSceneBridge.attachHardwareCrackOverlay(hostScene);
            VirtualXInputView controls = new VirtualXInputView(this);
            virtualInputView = controls;
            controls.setAlpha(
                    LauncherPreferences.virtualPadOpacity(this) / 100.0f);
            mLayout.addView(controls, new RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT,
                    RelativeLayout.LayoutParams.MATCH_PARENT));
            PacketAttackShadowOverlayView packetShadow =
                    new PacketAttackShadowOverlayView(this);
            packetAttackShadowOverlayView = packetShadow;
            RelativeLayout.LayoutParams packetLayout =
                    new RelativeLayout.LayoutParams(
                            RelativeLayout.LayoutParams.MATCH_PARENT,
                            RelativeLayout.LayoutParams.MATCH_PARENT);
            mLayout.addView(packetShadow, packetLayout);
            HostSceneBridge.attachPacketAttackShadowOverlay(packetShadow);
            if (BuildConfig.HLEIG_ROOM_AUDIT && onlineRoom) {
                SystemOverridePreviewView preview = new SystemOverridePreviewView(this);
                systemOverridePreview = preview;
                float density = getResources().getDisplayMetrics().density;
                RelativeLayout.LayoutParams layout = new RelativeLayout.LayoutParams(
                        Math.round(224 * density), Math.round(178 * density));
                layout.addRule(RelativeLayout.ALIGN_PARENT_END);
                layout.setMarginEnd(Math.round(12 * density));
                layout.topMargin = Math.round(46 * density);
                mLayout.addView(preview, layout);
                HostSceneBridge.attachSystemOverridePreview(preview);
                preview.setActive(activityResumed);
            }
            if (LauncherPreferences.diagnosticOverlayEnabled(this)) {
                DiagnosticOverlayView diagnostics = new DiagnosticOverlayView(this);
                diagnostics.setPowerStatus(
                        getBatteryPercent(), getBatteryTemperature());
                RelativeLayout.LayoutParams layout = new RelativeLayout.LayoutParams(
                        RelativeLayout.LayoutParams.WRAP_CONTENT,
                        RelativeLayout.LayoutParams.WRAP_CONTENT);
                layout.leftMargin = dp(16);
                layout.topMargin = dp(16);
                mLayout.addView(diagnostics, layout);
                diagnostics.bringToFront();
                diagnostics.start();
                diagnosticOverlayView = diagnostics;
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (nativeInitializationAllowed
                && !batteryReceiverRegistered
                && !isFinishing()) {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_BATTERY_CHANGED);
            registerReceiver(batteryReceiver, filter);
            batteryReceiverRegistered = true;
        }
        if (debugInputEnabled()
                && nativeInitializationAllowed
                && !debugInputReceiverRegistered
                && !isFinishing()) {
            IntentFilter filter = new IntentFilter(DEBUG_INPUT_ACTION);
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                registerReceiver(debugInputReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(debugInputReceiver, filter);
            }
            debugInputReceiverRegistered = true;
        }
    }

    @Override
    protected void onResume() {
        if (!nativeInitializationAllowed || !powerState.canEnterForeground()) {
            return;
        }
        PowerSafetyPolicy.Decision decision =
                powerState.enterForeground(getBatteryPercent(), getBatteryTemperature());
        if (!decision.isAllowed()) {
            stopForUnsafePower(decision);
            return;
        }
        cancelScheduledShutdown();
        setKeepScreenOn(true);
        activityResumed = true;
        super.onResume();
        HostSceneBridge.setHardwareCrackWindowActive(true);
        if (systemOverridePreview != null) systemOverridePreview.setActive(true);
    }

    @Override
    public void onBackPressed() {
        if (CampaignAssistant.collapse(this)) return;
        if (onlineRoom) {
            finish();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (onlineRoom && event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                onBackPressed();
            }
            return true;
        }
        if (activityResumed && physicalPad != null && physicalPad.key(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent event) {
        if (activityResumed && physicalPad != null && physicalPad.motion(event)) return true;
        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        if (!focused && physicalPad != null) physicalPad.clear();
        super.onWindowFocusChanged(focused);
    }

    @Override
    protected void onPause() {
        if (physicalPad != null) physicalPad.clear();
        activityResumed = false;
        HostSceneBridge.setHardwareCrackWindowActive(false);
        if (systemOverridePreview != null) systemOverridePreview.setActive(false);
        setKeepScreenOn(false);
        if (virtualInputView != null) {
            virtualInputView.releaseInput();
        }
        if (diagnosticOverlayView != null) {
            diagnosticOverlayView.stop();
        }
        if (nativeInitializationAllowed) {
            if (hostMovieAttached) {
                HostMovieBridge.stop();
            }
            UserDataPaths.logSnapshot("pause", this, GameDataLocator.find(this));
            PowerLifecycleStateMachine.BackgroundGrace grace =
                    powerState.enterBackground(isScreenInteractive());
            if (grace.scheduled && !isFinishing()) {
                scheduleShutdown(grace.delayMs);
            }
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (batteryReceiverRegistered) {
            unregisterReceiver(batteryReceiver);
            batteryReceiverRegistered = false;
        }
        if (debugInputReceiverRegistered) {
            unregisterReceiver(debugInputReceiver);
            debugInputReceiverRegistered = false;
        }
    }

    @Override
    protected void onDestroy() {
        if (physicalPad != null) {
            getSystemService(android.hardware.input.InputManager.class)
                    .unregisterInputDeviceListener(physicalPad);
            physicalPad.clear();
            physicalPad = null;
        }
        powerHandler.removeCallbacksAndMessages(null);
        releaseShutdownWakeLock();
        if (batteryReceiverRegistered) {
            unregisterReceiver(batteryReceiver);
            batteryReceiverRegistered = false;
        }
        if (debugInputReceiverRegistered) {
            unregisterReceiver(debugInputReceiver);
            debugInputReceiverRegistered = false;
        }
        if (hostMovieAttached) {
            HostMovieBridge.detach(this);
            hostMovieAttached = false;
        }
        virtualInputView = null;
        diagnosticOverlayView = null;
        if (hardwareCrackOverlayView != null) {
            HostSceneBridge.detachHardwareCrackOverlay(hardwareCrackOverlayView);
            hardwareCrackOverlayView = null;
        }
        if (packetAttackShadowOverlayView != null) {
            HostSceneBridge.detachPacketAttackShadowOverlay(
                    packetAttackShadowOverlayView);
            packetAttackShadowOverlayView = null;
        }
        if (systemOverridePreview != null) {
            HostSceneBridge.detachSystemOverridePreview(systemOverridePreview);
            systemOverridePreview = null;
        }
        setKeepScreenOn(false);
        powerState.destroy();
        if (scoreLease != null) {
            scoreLease.close();
            scoreLease = null;
        }
        super.onDestroy();
        if (campaignLease != null) {
            try {
                campaignLease.close();
            } catch (java.io.IOException failure) {
                Log.w("HLEIG", "Could not close campaign lease");
            }
            campaignLease = null;
        }
        if (isFinishing()) android.os.Process.killProcess(android.os.Process.myPid());
    }

    private static int debugButtonIndex(String key) {
        if (key == null) {
            return -1;
        }
        switch (key.toUpperCase(java.util.Locale.ROOT)) {
            case "A":
                return VirtualXInputGeometry.BUTTON_A;
            case "B":
                return VirtualXInputGeometry.BUTTON_B;
            case "X":
                return VirtualXInputGeometry.BUTTON_X;
            case "Y":
                return VirtualXInputGeometry.BUTTON_Y;
            case "START":
                return VirtualXInputGeometry.BUTTON_START;
            case "BACK":
                return VirtualXInputGeometry.BUTTON_BACK;
            case "DPAD_UP":
                return VirtualXInputGeometry.BUTTON_DPAD_UP;
            case "DPAD_DOWN":
                return VirtualXInputGeometry.BUTTON_DPAD_DOWN;
            case "DPAD_LEFT":
                return VirtualXInputGeometry.BUTTON_DPAD_LEFT;
            case "DPAD_RIGHT":
                return VirtualXInputGeometry.BUTTON_DPAD_RIGHT;
            default:
                return -1;
        }
    }

    private boolean debugInputEnabled() {
        return (getApplicationInfo().flags
                & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    private void stopForUnsafePower(PowerSafetyPolicy.Decision decision) {
        if (isFinishing()) {
            return;
        }
        stopForUnsafePower(runningMessage(decision));
    }

    private void stopForUnsafePower(String reason) {
        if (isFinishing()) {
            return;
        }
        powerState.unsafePower();
        setKeepScreenOn(false);
        cancelScheduledShutdown();
        Log.w(POWER_LOG_TAG, reason);
        Toast.makeText(this, "Power safety limit: " + reason, Toast.LENGTH_LONG).show();
        activityResumed = false;
        finishAndRemoveTask();
    }

    private void rejectAndFinish(PowerSafetyPolicy.Decision decision) {
        String message = startupMessage(decision);
        Log.w(POWER_LOG_TAG, message);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        finish();
    }

    private String startupMessage(PowerSafetyPolicy.Decision decision) {
        if (decision.limit == PowerSafetyPolicy.Limit.LOW_BATTERY) {
            return "Battery " + decision.batteryPercent
                    + "% is at the power-safety limit. Charge above "
                    + PowerSafetyPolicy.STOP_BATTERY_PERCENT
                    + "% before launching.";
        }
        if (decision.limit == PowerSafetyPolicy.Limit.HIGH_TEMPERATURE) {
            return "Battery temperature is too high. Let the device cool down.";
        }
        return "Power safety check failed.";
    }

    private String runningMessage(PowerSafetyPolicy.Decision decision) {
        if (decision.limit == PowerSafetyPolicy.Limit.LOW_BATTERY) {
            return "Battery at " + decision.batteryPercent + "%";
        }
        if (decision.limit == PowerSafetyPolicy.Limit.HIGH_TEMPERATURE) {
            return "Battery temperature "
                    + (decision.batteryTemperatureTenthsC / 10.0f) + " C";
        }
        return "Unknown power-safety state";
    }

    private void scheduleShutdown(long delayMs) {
        cancelScheduledShutdown();
        if (delayMs <= 0) {
            return;
        }
        PowerManager power = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (power != null) {
            shutdownWakeLock = power.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, SHUTDOWN_WAKE_LOCK_TAG);
            shutdownWakeLock.setReferenceCounted(false);
            // Cover main-thread delivery before the bounded shutdown runs.
            shutdownWakeLock.acquire(delayMs + 1000);
        }
        powerHandler.postDelayed(shutdownWhenBackgrounded, delayMs);
    }

    private void cancelScheduledShutdown() {
        powerHandler.removeCallbacks(shutdownWhenBackgrounded);
        releaseShutdownWakeLock();
    }

    private void releaseShutdownWakeLock() {
        if (shutdownWakeLock != null) {
            if (shutdownWakeLock.isHeld()) {
                shutdownWakeLock.release();
            }
            shutdownWakeLock = null;
        }
    }

    private void setKeepScreenOn(boolean keepOn) {
        if (getWindow() == null) {
            return;
        }
        if (keepOn) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private int getBatteryPercent() {
        Intent battery = getApplicationContext().registerReceiver(
                null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery == null) {
            return -1;
        }
        int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        return level >= 0 && scale > 0 ? level * 100 / scale : -1;
    }

    private int getBatteryTemperature() {
        Intent battery = getApplicationContext().registerReceiver(
                null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return battery != null
                ? battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
                : -1;
    }

    private boolean isScreenInteractive() {
        PowerManager power =
                (PowerManager) getSystemService(Context.POWER_SERVICE);
        return power == null || power.isInteractive();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected String getMainFunction() {
        // ReX_TITLE_APP exports the normal C entry point; SDL's sample app uses SDL_main.
        Log.i("HLEIG", "SDL main function = main");
        return "main";
    }

    @Override
    public void setOrientationBis(
            int width, int height, boolean resizable, String hint) {
        // SDL promotes a resizable portrait-sized startup window to FULL_USER.
        // The title only supports a landscape game surface.
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    @Override
    public void loadLibraries() {
        Log.i("HLEIG", "Loading SDL3 and main libraries");
        try {
            super.loadLibraries();
            Log.i("HLEIG", "SDL3 and main libraries loaded");
        } catch (Throwable error) {
            Log.e("HLEIG", "Native library load failed", error);
            throw error;
        }
    }

    @Override
    protected String[] getArguments() {
        File selected = GameDataLocator.find(this);
        if (!GameDataLocator.isReady(this)) {
            Log.w("HLEIG", "No default.xex found in external or private game root; "
                    + "stage x360rs_verified/58410A7B before launch");
        }
        String root = selected.getAbsolutePath();
        File cacheRoot = new File(getCacheDir(), "rexglue");
        cacheRoot.mkdirs();
        String cache = cacheRoot.getAbsolutePath();
        File userRoot = lanProfile != null ? lanProfile : CampaignCheckpoint.userRoot(this, getIntent());
        String user = userRoot.getAbsolutePath();
        Log.i("HLEIG", "SDL game root = " + root);
        Log.i("HLEIG", "ReXGlue cache root = " + cache);
        Log.i("HLEIG", "ReXGlue user root = " + user);
        UserDataPaths.logSnapshot("launch", this, selected);
        List<String> arguments = new ArrayList<>();
        arguments.add("--title.game_root=" + root);
        arguments.add("--app.cache_root=" + cache);
        arguments.add("--app.user_root=" + user);
        if (roomFrameAudit != null) {
            arguments.add("--log.file_name=" + roomFrameAudit.getAbsolutePath() + ".log");
        }
        arguments.add("--hid.mnk_mode=true");
        if (GameDataPackage.isInstalled(this)) {
            File font = new File(GameDataPackage.root(this), "fonts/SweiShearSansCJKsc-Regular-story.ttf");
            if (font.isFile()) {
                arguments.add("--lan.chinese_font=" + font.getAbsolutePath());
            }
        }
        for (LauncherPreferences.GraphicsOption option : LauncherPreferences.GraphicsOption.values()) {
            if (option == LauncherPreferences.GraphicsOption.MOVIE_GPU_YIELD) {
                continue;
            }
            LauncherPreferences.GraphicsMode mode = LauncherPreferences.graphicsMode(this, option);
            String argument = option.argument(mode);
            if (argument != null) {
                arguments.add(argument);
            }
            Log.i("HLEIG-GFX", option.setting + " requested=" + mode.savedValue
                    + " launch=" + (argument == null ? "engine-default" : argument));
        }
        if (CampaignCheckpoint.isStoryJump(getIntent())
                || lanProfile != null || UserDataPaths.usesInstalledTitleMode(this, userRoot)) {
            Log.i("HLEIG-SAVE", "launch persisted-xbla-license=1");
            arguments.add("--kernel.license_mask=1");
        }
        return arguments.toArray(new String[0]);
    }

}
