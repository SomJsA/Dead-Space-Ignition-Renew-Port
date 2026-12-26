package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public final class UserDataPathsTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    private final File userRoot = new File("app-files", "user");

    @Test
    public void restoresOnlyValidLocalXblaUnlockForThisTitle() throws IOException {
        File root = directory.getRoot();
        assertFalse(UserDataPaths.hasLocalXblaUnlock(root));
        File marker = new File(directory.newFolder("marketplace"), "58410A7B.license");
        String metadata = "title_id = 1480657531\r\noffer_id = 6359375672221106177\r\n";

        Files.write(marker.toPath(), (metadata + "license_mask = 0\r\n")
                .getBytes(StandardCharsets.UTF_8));
        assertFalse(UserDataPaths.hasLocalXblaUnlock(root));

        Files.write(marker.toPath(), (metadata + "license_mask = 1\r\n")
                .getBytes(StandardCharsets.UTF_8));
        assertTrue(UserDataPaths.hasLocalXblaUnlock(root));

        Files.write(marker.toPath(), ("title_id = 42\noffer_id = 6359375672221106177\n"
                + "license_mask = 1\n").getBytes(StandardCharsets.UTF_8));
        assertFalse(UserDataPaths.hasLocalXblaUnlock(root));
    }

    @Test
    public void restoresTheLegacyPcCheckpointMarker() throws IOException {
        File marker = new File(directory.newFolder("marketplace"), "58410A7B.license");
        Files.write(marker.toPath(), ("title_id = 1480658555\n"
                + "offer_id = 6367899951886498305\nlicense_mask = 1\n"
                + "source = \"local_xbla_unlock\"\n").getBytes(StandardCharsets.UTF_8));

        assertTrue(UserDataPaths.hasLocalXblaUnlock(directory.getRoot()));
    }

    @Test
    public void profileSettingsUseTitleAndDefaultProfileDirectory() {
        File titleRoot = new File(userRoot, "58410A7B");
        File profileRoot = new File(titleRoot, "profile");
        File expected = new File(profileRoot, "User");

        assertEquals(expected, UserDataPaths.profileSettingsRoot(userRoot));
        assertEquals(profileRoot, UserDataPaths.profileRoot(userRoot));
    }

    @Test
    public void savedGamesUseXuidTitleAndSavedGameContentType() {
        File profileRoot = new File(userRoot, "B13EBABEBABEBABE");
        File titleRoot = new File(profileRoot, "58410A7B");
        File expected = new File(titleRoot, "00000001");

        assertEquals(expected, UserDataPaths.savedGameContentRoot(userRoot));
    }

    @Test
    public void misplacedProfileIsCheckedUnderGameRoot() {
        File gameRoot = new File("game-data", "58410A7B");

        assertEquals(new File(gameRoot, "profile"),
                UserDataPaths.misplacedGameProfileRoot(gameRoot));
    }
}
