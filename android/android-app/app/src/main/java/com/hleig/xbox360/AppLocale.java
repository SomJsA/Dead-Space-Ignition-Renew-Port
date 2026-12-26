package com.hleig.xbox360;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.LocaleList;
import java.util.Locale;

final class AppLocale {
    private static volatile String capturedDeviceLanguageTag;

    private AppLocale() {}

    static Context wrap(Context context) {
        String deviceTag = captureDeviceLanguageTag();
        capturedDeviceLanguageTag = deviceTag;
        Locale locale = Locale.forLanguageTag(
                resolveLanguageTag(LauncherPreferences.languageTag(context), deviceTag));
        Locale.setDefault(locale);
        Configuration configuration = new Configuration(
                context.getResources().getConfiguration());
        configuration.setLocale(locale);
        configuration.setLayoutDirection(locale);
        return context.createConfigurationContext(configuration);
    }

    static String deviceLanguageTag() {
        String captured = capturedDeviceLanguageTag;
        return captured != null ? captured : captureDeviceLanguageTag();
    }

    static String resolveLanguageTag(String preferenceTag, String deviceLanguageTag) {
        return LauncherPreferences.LANGUAGE_SYSTEM.equals(preferenceTag)
                ? deviceLanguageTag
                : preferenceTag;
    }

    private static String captureDeviceLanguageTag() {
        LocaleList locales = Resources.getSystem().getConfiguration().getLocales();
        if (!locales.isEmpty()) {
            return locales.get(0).toLanguageTag();
        }
        return Locale.ROOT.toLanguageTag();
    }
}
