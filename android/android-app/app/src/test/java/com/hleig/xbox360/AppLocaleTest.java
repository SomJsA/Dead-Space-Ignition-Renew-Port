package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class AppLocaleTest {
    @Test
    public void systemUiLanguageFollowsCapturedDeviceLocale() {
        assertEquals("zh-Hant-TW",
                AppLocale.resolveLanguageTag(
                        LauncherPreferences.LANGUAGE_SYSTEM, "zh-Hant-TW"));
    }

    @Test
    public void explicitUiLanguageDoesNotReplaceDeviceLocale() {
        assertEquals(LauncherPreferences.LANGUAGE_ENGLISH,
                AppLocale.resolveLanguageTag(
                        LauncherPreferences.LANGUAGE_ENGLISH, "zh-Hant-TW"));
    }
}
