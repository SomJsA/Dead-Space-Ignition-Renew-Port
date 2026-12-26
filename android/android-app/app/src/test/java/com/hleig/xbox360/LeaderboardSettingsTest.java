package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LeaderboardSettingsTest {
    @Test
    public void freshSettingsAndBlankCustomOriginKeepOnlineDisabled() {
        LeaderboardSettings fresh = new LeaderboardSettings(LeaderboardSettings.OFF, "", "", "");
        LeaderboardSettings incomplete = new LeaderboardSettings(
                LeaderboardSettings.CUSTOM, "  ", "test-token", "12***45");

        assertFalse(fresh.hasServer());
        assertFalse(incomplete.hasServer());
        assertEquals("", incomplete.customOrigin);
        assertEquals("", incomplete.customToken);
        assertEquals("", incomplete.maskedCode);
    }

    @Test
    public void retiredPresetModeCannotActivateStoredCredentials() {
        LeaderboardSettings retired = new LeaderboardSettings(
                0, "https://retired.example", "test-token", "12***45");

        assertFalse(retired.hasServer());
        assertEquals(LeaderboardSettings.OFF, retired.mode);
        assertEquals("", retired.customOrigin);
        assertEquals("", retired.customToken);
        assertEquals("", retired.maskedCode);
    }

    @Test
    public void explicitlyConfiguredCustomSettingsRetainTheirOwnOrigin() {
        LeaderboardSettings custom = new LeaderboardSettings(
                LeaderboardSettings.CUSTOM, "https://custom.example", "test-token", "12***45");

        assertTrue(custom.hasServer());
        assertEquals("https://custom.example", custom.customOrigin);
        assertEquals("test-token", custom.customToken);
        assertEquals("12***45", custom.maskedCode);
    }

    @Test
    public void internationalDecimalDigitsAndLeadingZerosKeepTheSameCode() {
        String digits = LeaderboardSettings.normalizeCode("０١2٣４5６7８");
        assertEquals("012345678", digits);
        assertEquals("012***678", LeaderboardSettings.maskCode(digits));
        assertEquals("***", LeaderboardSettings.maskCode("000123"));
        assertThrows(IllegalArgumentException.class, () -> LeaderboardSettings.normalizeCode("12.3"));
    }

    @Test
    public void customServerAcceptsOnlyAnHttpOrigin() {
        assertEquals("https://example.test", LeaderboardSettings.normalizeOrigin("HTTPS://Example.Test:443/"));
        assertEquals("http://[::1]:8787", LeaderboardSettings.normalizeOrigin("http://[::1]:8787"));
        assertThrows(IllegalArgumentException.class, () ->
                LeaderboardSettings.normalizeOrigin("https://test:secret@example.test"));
        assertThrows(IllegalArgumentException.class, () ->
                LeaderboardSettings.normalizeOrigin("https://example.test/v2"));
    }
}
