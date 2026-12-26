package com.hleig.xbox360;

import android.content.Context;
import android.content.SharedPreferences;

final class LauncherPreferences {
    private static final String STORE = "launcher";
    static final String LANGUAGE = "language_tag";
    static final String SUBTITLE_LANGUAGE = "subtitle_language_tag";
    static final String GUEST_TEXT_LANGUAGE = "guest_text_language_tag";
    private static final String SUBTITLES = "subtitles_enabled";
    private static final String HOST_MOVIE = "host_movie_enabled";
    private static final String DIAGNOSTIC_OVERLAY = "diagnostic_overlay_enabled";
    private static final String PAD_OPACITY = "virtual_pad_opacity";

    static final String LANGUAGE_SYSTEM = "system";
    static final String LANGUAGE_CHINESE = "zh-CN";
    static final String LANGUAGE_ENGLISH = "en";
    static final int MIN_PAD_OPACITY = 20;
    static final int MAX_PAD_OPACITY = 100;
    static final int DEFAULT_PAD_OPACITY = 70;
    static final boolean DEFAULT_SUBTITLES_ENABLED = false;
    static final boolean DEFAULT_HOST_MOVIE_ENABLED = false;

    enum GraphicsMode {
        AUTO("auto", R.string.launcher_graphics_auto),
        ON("on", R.string.launcher_graphics_on),
        OFF("off", R.string.launcher_graphics_off);

        final String savedValue;
        final int label;

        GraphicsMode(String savedValue, int label) {
            this.savedValue = savedValue;
            this.label = label;
        }
    }

    enum GraphicsOption {
        ASYNC_SHADERS("gpu.xenos.async_shader_compilation",
                R.string.launcher_graphics_async_shaders),
        NATIVE_2X_MSAA("gpu.xenos.native_2x_msaa", R.string.launcher_graphics_native_2x),
        MOVIE_GPU_YIELD("movie_gpu_yield", R.string.launcher_graphics_movie_gpu_yield);

        final String setting;
        final int label;

        GraphicsOption(String setting, int label) {
            this.setting = setting;
            this.label = label;
        }

        String argument(GraphicsMode mode) {
            if (this == MOVIE_GPU_YIELD || mode == GraphicsMode.AUTO) {
                return null;
            }
            return "--" + setting + "=" + (mode == GraphicsMode.ON);
        }
    }

    private LauncherPreferences() {}

    private static SharedPreferences store(Context context) {
        return context.getSharedPreferences(STORE, Context.MODE_PRIVATE);
    }

    static String languageTag(Context context) {
        return store(context).getString(LANGUAGE, LANGUAGE_ENGLISH);
    }

    static void setLanguageTag(Context context, String value) {
        store(context).edit().putString(LANGUAGE, value).apply();
    }

    static String subtitleLanguageTag(Context context) {
        return store(context).getString(SUBTITLE_LANGUAGE, LANGUAGE_SYSTEM);
    }

    static void setSubtitleLanguageTag(Context context, String value) {
        store(context).edit().putString(SUBTITLE_LANGUAGE, value).apply();
    }

    static String guestTextLanguageTag(Context context) {
        return store(context).getString(GUEST_TEXT_LANGUAGE, LANGUAGE_SYSTEM);
    }

    static void setGuestTextLanguageTag(Context context, String value) {
        store(context).edit().putString(GUEST_TEXT_LANGUAGE, value).apply();
    }

    static boolean subtitlesEnabled(Context context) {
        return store(context).getBoolean(SUBTITLES, DEFAULT_SUBTITLES_ENABLED);
    }

    static void setSubtitlesEnabled(Context context, boolean enabled) {
        store(context).edit().putBoolean(SUBTITLES, enabled).apply();
    }

    static boolean hostMovieEnabled(Context context) {
        return store(context).getBoolean(HOST_MOVIE, DEFAULT_HOST_MOVIE_ENABLED);
    }

    static void setHostMovieEnabled(Context context, boolean enabled) {
        store(context).edit().putBoolean(HOST_MOVIE, enabled).apply();
    }

    static GraphicsMode graphicsMode(Context context, GraphicsOption option) {
        String value;
        try {
            value = store(context).getString(option.setting, null);
        } catch (ClassCastException ignored) {
            return GraphicsMode.AUTO;
        }
        for (GraphicsMode mode : GraphicsMode.values()) {
            if (mode.savedValue.equals(value)) {
                return mode;
            }
        }
        return GraphicsMode.AUTO;
    }

    static void setGraphicsMode(Context context, GraphicsOption option, GraphicsMode mode) {
        store(context).edit().putString(option.setting, mode.savedValue).apply();
    }

    static void usePreviewDefaults(Context context) {
        SharedPreferences preferences = store(context);
        SharedPreferences.Editor edit = preferences.edit();
        if (!preferences.contains(LANGUAGE)) {
            edit.putString(LANGUAGE, LANGUAGE_CHINESE);
        }
        if (!preferences.contains(SUBTITLE_LANGUAGE)) {
            edit.putString(SUBTITLE_LANGUAGE, LANGUAGE_CHINESE);
        }
        if (!preferences.contains(SUBTITLES)) {
            edit.putBoolean(SUBTITLES, true);
        }
        if (!preferences.contains(HOST_MOVIE)) {
            edit.putBoolean(HOST_MOVIE, true);
        }
        edit.apply();
    }

    static boolean diagnosticOverlayEnabled(Context context) {
        return store(context).getBoolean(DIAGNOSTIC_OVERLAY, false);
    }

    static void setDiagnosticOverlayEnabled(Context context, boolean enabled) {
        store(context).edit().putBoolean(DIAGNOSTIC_OVERLAY, enabled).apply();
    }

    static int virtualPadOpacity(Context context) {
        return clampPadOpacity(
                store(context).getInt(PAD_OPACITY, DEFAULT_PAD_OPACITY));
    }

    static void setVirtualPadOpacity(Context context, int percent) {
        store(context).edit().putInt(PAD_OPACITY, clampPadOpacity(percent)).apply();
    }

    static void reset(Context context) {
        store(context).edit().clear().apply();
    }

    static int clampPadOpacity(int percent) {
        return Math.max(MIN_PAD_OPACITY, Math.min(MAX_PAD_OPACITY, percent));
    }
}
