package com.hleig.xbox360;

import android.app.Activity;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34, qualifiers="zh-rCN-sw360dp-w792dp-h360dp-land-mdpi")
public class ServiceBaseTest {
    @Test public void cleanInstallIsOffline() {
        try (org.robolectric.android.controller.ActivityController<Activity> a =
             Robolectric.buildActivity(Activity.class).setup()) {
            LeaderboardSettings s = LeaderboardSettings.read(a.get());
            assertFalse(s.hasServer());
            assertEquals("", s.customOrigin);
            assertEquals("", s.customToken);
            assertEquals("", s.maskedCode);
        }
    }
    @Test public void stalePresetsHaveNoCredentials() {
        for(int mode: new int[] {LeaderboardSettings.OFF, 999, -1}) {
            LeaderboardSettings old = new LeaderboardSettings(mode,
                "https://example.org/hleig", "not-a-real-token", "123***456");
            assertFalse(old.hasServer());
            assertEquals("", old.customOrigin);
            assertEquals("", old.customToken);
            assertEquals("", old.maskedCode);
        }
        assertFalse(new LeaderboardSettings(LeaderboardSettings.CUSTOM, "  ", "fake", "").hasServer());
    }
    @Test public void exactCustomBase() {
        assertEquals("https://example.org/hleig", LeaderboardSettings.normalizeOrigin("https://Example.org:443/hleig/"));
        assertEquals("https://example.org", LeaderboardSettings.normalizeOrigin("https://Example.org/"));
        assertEquals("http://127.0.0.1:8787", LeaderboardSettings.normalizeOrigin("http://127.0.0.1:8787/"));
        assertTrue(new LeaderboardSettings(LeaderboardSettings.CUSTOM, "https://example.org/hleig", "", "").hasServer());
    }
    @Test public void rejectInvalidAddress() {
        for(String suffix : new String[]{"/v1","/hleig/v1","/hleig//","/hleig?x","/hleig#x","/%68leig","/hleig/../other","/hleig%2f",":0",":70000"}) {
            assertThrows(IllegalArgumentException.class, () -> LeaderboardSettings.normalizeOrigin("https://example.org" + suffix));
        }
        for(String addr : new String[]{"ftp://example.org","https://name@example.org","https://","example.org"}) {
            assertThrows(IllegalArgumentException.class, () -> LeaderboardSettings.normalizeOrigin(addr));
        }
    }
    @Test public void codesAndLabels() {
        assertEquals("123456789", LeaderboardSettings.normalizeCode("１２３４５６７８９"));
        assertEquals("123***789", LeaderboardSettings.maskCode("123456789"));
        assertEquals("***", LeaderboardSettings.maskCode("654321"));
        assertThrows(IllegalArgumentException.class, () -> LeaderboardSettings.normalizeCode("3X4"));
        assertFalse(LeaderboardSettings.validToken("one two"));
        assertFalse(LeaderboardSettings.validToken("a\nb"));
    }
}
