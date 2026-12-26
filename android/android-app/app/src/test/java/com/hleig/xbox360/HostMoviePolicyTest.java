package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class HostMoviePolicyTest {
    @Test
    public void backgroundLoopRequiresGuestCompositing() {
        assertTrue(HostMoviePolicy.requiresGuestCompositing("Blood.bik"));
        assertTrue(HostMoviePolicy.requiresGuestCompositing(
                "Resource\\Movies\\Blood.BIK"));
    }

    @Test
    public void storyMovieCanUseHostPresentation() {
        assertFalse(HostMoviePolicy.requiresGuestCompositing("EaHd.bik"));
        assertFalse(HostMoviePolicy.requiresGuestCompositing(
                "Resource/Movies/Intro_02.bik"));
    }

    @Test
    public void baseNameNormalizesPathAndExtension() {
        assertEquals("blood",
                HostMoviePolicy.baseName("Resource\\Movies\\Blood.bik"));
        assertEquals("e ahd",
                HostMoviePolicy.baseName("E Ahd.BIK"));
    }
}
