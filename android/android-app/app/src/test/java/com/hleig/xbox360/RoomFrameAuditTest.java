package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class RoomFrameAuditTest {
    @Rule public final TemporaryFolder files = new TemporaryFolder();

    @Test public void disallowedSessionLeavesCaptureArmedForNextRoom() throws Exception {
        File request = files.newFile(RoomFrameAudit.REQUEST);
        assertNull(RoomFrameAudit.claim(files.getRoot(), false));
        assertTrue(request.isFile());
        assertFalse(new File(files.getRoot(), RoomFrameAudit.DIRECTORY).exists());
    }

    @Test public void eachRequestIsConsumedOnceAndGetsAnIndependentPath() throws Exception {
        assertNull(RoomFrameAudit.claim(files.getRoot(), true));
        File request = files.newFile(RoomFrameAudit.REQUEST);
        File first = RoomFrameAudit.claim(files.getRoot(), true);
        assertNotNull(first);
        assertEquals(new File(files.getRoot(), RoomFrameAudit.DIRECTORY), first.getParentFile());
        assertFalse(request.exists());
        assertNull(RoomFrameAudit.claim(files.getRoot(), true));
        files.newFile(RoomFrameAudit.REQUEST);
        File second = RoomFrameAudit.claim(files.getRoot(), true);
        assertNotNull(second);
        assertNotEquals(first, second);
    }
}
