package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;

public final class LauncherPreferencesTest {
    private Context context;

    @Before
    public void setUp() {
        context = new ContextWrapper(null) {
            private final SharedPreferences preferences = new MemorySharedPreferences();

            @Override
            public SharedPreferences getSharedPreferences(String name, int mode) {
                return preferences;
            }
        };
    }

    @Test
    public void defaultsMatchProductSafetyAndPlaybackPolicy() {
        assertEquals(LauncherPreferences.LANGUAGE_ENGLISH,
                LauncherPreferences.languageTag(context));
        assertEquals(LauncherPreferences.LANGUAGE_SYSTEM,
                LauncherPreferences.subtitleLanguageTag(context));
        assertEquals(LauncherPreferences.LANGUAGE_SYSTEM,
                LauncherPreferences.guestTextLanguageTag(context));
        assertFalse(LauncherPreferences.subtitlesEnabled(context));
        assertFalse(LauncherPreferences.hostMovieEnabled(context));
        assertFalse(LauncherPreferences.diagnosticOverlayEnabled(context));
        assertEquals(LauncherPreferences.DEFAULT_PAD_OPACITY,
                LauncherPreferences.virtualPadOpacity(context));
    }

    @Test
    public void allLauncherSettingsRoundTripIndependently() {
        LauncherPreferences.setLanguageTag(context, LauncherPreferences.LANGUAGE_CHINESE);
        LauncherPreferences.setSubtitleLanguageTag(
                context, LauncherPreferences.LANGUAGE_ENGLISH);
        LauncherPreferences.setGuestTextLanguageTag(context, "zh-Hant-TW");
        LauncherPreferences.setSubtitlesEnabled(context, true);
        LauncherPreferences.setHostMovieEnabled(context, true);
        LauncherPreferences.setDiagnosticOverlayEnabled(context, true);
        LauncherPreferences.setVirtualPadOpacity(context, 58);

        assertEquals(LauncherPreferences.LANGUAGE_CHINESE,
                LauncherPreferences.languageTag(context));
        assertEquals(LauncherPreferences.LANGUAGE_ENGLISH,
                LauncherPreferences.subtitleLanguageTag(context));
        assertEquals("zh-Hant-TW", LauncherPreferences.guestTextLanguageTag(context));
        assertTrue(LauncherPreferences.subtitlesEnabled(context));
        assertTrue(LauncherPreferences.hostMovieEnabled(context));
        assertTrue(LauncherPreferences.diagnosticOverlayEnabled(context));
        assertEquals(58, LauncherPreferences.virtualPadOpacity(context));
    }

    @Test
    public void subtitleSwitchAndLanguageDoNotMutateOtherLocales() {
        LauncherPreferences.setLanguageTag(context, LauncherPreferences.LANGUAGE_CHINESE);
        LauncherPreferences.setGuestTextLanguageTag(context, "zh-Hant-TW");
        LauncherPreferences.setSubtitleLanguageTag(
                context, LauncherPreferences.LANGUAGE_ENGLISH);
        LauncherPreferences.setSubtitlesEnabled(context, true);

        assertEquals(LauncherPreferences.LANGUAGE_CHINESE,
                LauncherPreferences.languageTag(context));
        assertEquals("zh-Hant-TW", LauncherPreferences.guestTextLanguageTag(context));
        assertEquals(LauncherPreferences.LANGUAGE_ENGLISH,
                LauncherPreferences.subtitleLanguageTag(context));

        LauncherPreferences.setSubtitlesEnabled(context, false);
        assertEquals(LauncherPreferences.LANGUAGE_ENGLISH,
                LauncherPreferences.subtitleLanguageTag(context));
    }

    @Test
    public void graphicsChoicesOverrideOnlyTheirOwnStartupSettings() {
        LauncherPreferences.GraphicsOption shaders =
                LauncherPreferences.GraphicsOption.ASYNC_SHADERS;
        LauncherPreferences.GraphicsOption msaa =
                LauncherPreferences.GraphicsOption.NATIVE_2X_MSAA;
        LauncherPreferences.GraphicsOption movie =
                LauncherPreferences.GraphicsOption.MOVIE_GPU_YIELD;
        assertNull(shaders.argument(LauncherPreferences.graphicsMode(context, shaders)));
        assertNull(msaa.argument(LauncherPreferences.graphicsMode(context, msaa)));
        assertEquals(LauncherPreferences.GraphicsMode.AUTO,
                LauncherPreferences.graphicsMode(context, movie));

        LauncherPreferences.setGraphicsMode(context, shaders, LauncherPreferences.GraphicsMode.OFF);
        LauncherPreferences.setGraphicsMode(context, msaa, LauncherPreferences.GraphicsMode.ON);
        LauncherPreferences.setGraphicsMode(context, movie, LauncherPreferences.GraphicsMode.ON);
        assertEquals("--gpu.xenos.async_shader_compilation=false",
                shaders.argument(LauncherPreferences.graphicsMode(context, shaders)));
        assertEquals("--gpu.xenos.native_2x_msaa=true",
                msaa.argument(LauncherPreferences.graphicsMode(context, msaa)));
        assertEquals(LauncherPreferences.GraphicsMode.ON,
                LauncherPreferences.graphicsMode(context, movie));
        assertNull(movie.argument(LauncherPreferences.graphicsMode(context, movie)));

        LauncherPreferences.reset(context);
        assertNull(shaders.argument(LauncherPreferences.graphicsMode(context, shaders)));
        assertNull(msaa.argument(LauncherPreferences.graphicsMode(context, msaa)));
        assertEquals(LauncherPreferences.GraphicsMode.AUTO,
                LauncherPreferences.graphicsMode(context, movie));
    }

    @Test
    public void invalidGraphicsPreferencesUseAuto() {
        LauncherPreferences.GraphicsOption shaders =
                LauncherPreferences.GraphicsOption.ASYNC_SHADERS;
        LauncherPreferences.GraphicsOption msaa =
                LauncherPreferences.GraphicsOption.NATIVE_2X_MSAA;
        context.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit()
                .putString(shaders.setting, "unknown")
                .putBoolean(msaa.setting, true)
                .apply();

        assertEquals(LauncherPreferences.GraphicsMode.AUTO,
                LauncherPreferences.graphicsMode(context, shaders));
        assertEquals(LauncherPreferences.GraphicsMode.AUTO,
                LauncherPreferences.graphicsMode(context, msaa));
    }

    @Test
    public void virtualPadOpacityIsClampedToVisibleRange() {
        LauncherPreferences.setVirtualPadOpacity(context, 1);
        assertEquals(LauncherPreferences.MIN_PAD_OPACITY,
                LauncherPreferences.virtualPadOpacity(context));

        LauncherPreferences.setVirtualPadOpacity(context, 101);
        assertEquals(LauncherPreferences.MAX_PAD_OPACITY,
                LauncherPreferences.virtualPadOpacity(context));
    }

    @Test
    public void resetRestoresEveryDefault() {
        LauncherPreferences.setLanguageTag(context, LauncherPreferences.LANGUAGE_ENGLISH);
        LauncherPreferences.setSubtitleLanguageTag(
                context, LauncherPreferences.LANGUAGE_ENGLISH);
        LauncherPreferences.setGuestTextLanguageTag(context, "en");
        LauncherPreferences.setSubtitlesEnabled(context, true);
        LauncherPreferences.setHostMovieEnabled(context, true);
        LauncherPreferences.setDiagnosticOverlayEnabled(context, true);
        LauncherPreferences.setVirtualPadOpacity(context, 92);

        LauncherPreferences.reset(context);

        assertEquals(LauncherPreferences.LANGUAGE_ENGLISH,
                LauncherPreferences.languageTag(context));
        assertEquals(LauncherPreferences.LANGUAGE_SYSTEM,
                LauncherPreferences.subtitleLanguageTag(context));
        assertEquals(LauncherPreferences.LANGUAGE_SYSTEM,
                LauncherPreferences.guestTextLanguageTag(context));
        assertFalse(LauncherPreferences.subtitlesEnabled(context));
        assertFalse(LauncherPreferences.hostMovieEnabled(context));
        assertFalse(LauncherPreferences.diagnosticOverlayEnabled(context));
        assertEquals(LauncherPreferences.DEFAULT_PAD_OPACITY,
                LauncherPreferences.virtualPadOpacity(context));
    }

    private static final class MemorySharedPreferences implements SharedPreferences {
        private final Map<String, Object> values = new HashMap<>();
        private final Set<OnSharedPreferenceChangeListener> listeners = new HashSet<>();

        @Override
        public Map<String, ?> getAll() {
            return Collections.unmodifiableMap(values);
        }

        @Override
        public String getString(String key, String fallback) {
            Object value = values.get(key);
            return value == null ? fallback : (String) value;
        }

        @Override
        @SuppressWarnings("unchecked")
        public Set<String> getStringSet(String key, Set<String> fallback) {
            Object value = values.get(key);
            return value == null
                    ? fallback
                    : Collections.unmodifiableSet((Set<String>) value);
        }

        @Override
        public int getInt(String key, int fallback) {
            Object value = values.get(key);
            return value == null ? fallback : (Integer) value;
        }

        @Override
        public long getLong(String key, long fallback) {
            Object value = values.get(key);
            return value == null ? fallback : (Long) value;
        }

        @Override
        public float getFloat(String key, float fallback) {
            Object value = values.get(key);
            return value == null ? fallback : (Float) value;
        }

        @Override
        public boolean getBoolean(String key, boolean fallback) {
            Object value = values.get(key);
            return value == null ? fallback : (Boolean) value;
        }

        @Override
        public boolean contains(String key) {
            return values.containsKey(key);
        }

        @Override
        public Editor edit() {
            return new MemoryEditor();
        }

        @Override
        public void registerOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) {
            listeners.add(listener);
        }

        @Override
        public void unregisterOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) {
            listeners.remove(listener);
        }

        private final class MemoryEditor implements Editor {
            private final Map<String, Object> pending = new HashMap<>();
            private final Set<String> removed = new HashSet<>();
            private boolean clear;

            @Override
            public Editor putString(String key, String value) {
                return stage(key, value);
            }

            @Override
            public Editor putStringSet(String key, Set<String> value) {
                return stage(key, value == null ? null : new HashSet<>(value));
            }

            @Override
            public Editor putInt(String key, int value) {
                return stage(key, value);
            }

            @Override
            public Editor putLong(String key, long value) {
                return stage(key, value);
            }

            @Override
            public Editor putFloat(String key, float value) {
                return stage(key, value);
            }

            @Override
            public Editor putBoolean(String key, boolean value) {
                return stage(key, value);
            }

            @Override
            public Editor remove(String key) {
                removed.add(key);
                pending.remove(key);
                return this;
            }

            @Override
            public Editor clear() {
                clear = true;
                pending.clear();
                removed.clear();
                return this;
            }

            @Override
            public boolean commit() {
                apply();
                return true;
            }

            @Override
            public void apply() {
                if (clear) {
                    values.clear();
                }
                for (String key : removed) {
                    values.remove(key);
                }
                values.putAll(pending);
            }

            private Editor stage(String key, Object value) {
                pending.put(key, value);
                removed.remove(key);
                return this;
            }
        }
    }
}
