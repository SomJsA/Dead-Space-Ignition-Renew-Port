package com.hleig.xbox360;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class PacketAttackShadowSnapshotTest {
    private static int[] validFields() {
        int[] fields = new int[PacketAttackShadowSnapshot.FIELD_COUNT];
        fields[PacketAttackShadowSnapshot.SCENE] = 0x10203040;
        fields[PacketAttackShadowSnapshot.HANDLE_24] = 0x50607080;
        fields[PacketAttackShadowSnapshot.REACTION_4D8] = 3;
        fields[PacketAttackShadowSnapshot.COURSE_4DC] = 4;
        fields[PacketAttackShadowSnapshot.EVENT_MODE_4E4] = 5;
        fields[PacketAttackShadowSnapshot.CACHED_HANDLE_4E8] = 6;
        fields[PacketAttackShadowSnapshot.PLAYER_SLOT_4D0] = 2;
        fields[PacketAttackShadowSnapshot.RESOURCE_CE0] = 10;
        fields[PacketAttackShadowSnapshot.RESOURCE_CE4] = 11;
        fields[PacketAttackShadowSnapshot.RESOURCE_CE8] = 12;
        fields[PacketAttackShadowSnapshot.ENGINE_434] = 0x90A0B0C0;
        fields[PacketAttackShadowSnapshot.ENGINE_OFFSET_71DC] = 7;
        fields[PacketAttackShadowSnapshot.ENGINE_OFFSET_7A0C] = 1;
        fields[PacketAttackShadowSnapshot.CLASS_TABLE] = 0x820E81E0;
        fields[PacketAttackShadowSnapshot.TRAIL_FLAG_4EC] = 1;
        fields[PacketAttackShadowSnapshot.TRAIL_INDEX_4F0] = 3;
        fields[PacketAttackShadowSnapshot.TRAIL_GAP_A_4F4] = 250;
        fields[PacketAttackShadowSnapshot.TRAIL_GAP_B_4F8] = 250;
        fields[PacketAttackShadowSnapshot.TRAIL_CAPACITY_504] = 250;
        fields[PacketAttackShadowSnapshot.STYLE_478] = 4;
        fields[PacketAttackShadowSnapshot.PACKED_COLOR_4CC] = 0xFF25AFC4;
        fields[PacketAttackShadowSnapshot.PATH_ACTIVE_D38] = 1;
        fields[PacketAttackShadowSnapshot.PATH_LOOKUP_D3C] = 7;
        fields[PacketAttackShadowSnapshot.PATH_LOOKUP_D40] = 8;
        fields[PacketAttackShadowSnapshot.ANIMATION_TICK_D44] = 9;
        return fields;
    }

    private static float[] validFrame() {
        float[] frame = new float[PacketAttackShadowSnapshot.FLOAT_COUNT];
        frame[PacketAttackShadowSnapshot.FLOAT_STEERING] = -0.75f;
        frame[PacketAttackShadowSnapshot.FLOAT_POSITION_X] = 12.5f;
        frame[PacketAttackShadowSnapshot.FLOAT_POSITION_Y] = -4.25f;
        frame[PacketAttackShadowSnapshot.FLOAT_POSITION_Z] = 0.5f;
        for (int index = 0; index < 3; ++index) {
            frame[PacketAttackShadowSnapshot.FLOAT_TRAIL_START + index * 2] =
                    100.0f - index;
            frame[PacketAttackShadowSnapshot.FLOAT_TRAIL_START + index * 2 + 1] =
                    200.0f + index;
        }
        return frame;
    }

    @Test
    public void validSampleKeepsScalarsAndTrail() {
        PacketAttackShadowSnapshot snapshot =
                PacketAttackShadowSnapshot.fromPublish(
                        validFields(), validFrame(), 9);

        assertNotNull(snapshot);
        assertEquals(9, snapshot.sequence);
        assertEquals(12.5f, snapshot.positionX(), 0.0f);
        assertEquals(-4.25f, snapshot.positionY(), 0.0f);
        assertEquals(0.5f, snapshot.positionZ(), 0.0f);
        assertEquals(3, snapshot.visibleTrailCount());
        assertEquals(100.0f, snapshot.trailX(0), 0.0f);
        assertEquals(202.0f, snapshot.trailY(2), 0.0f);
        String summary = snapshot.summary();
        assertTrue(summary.contains("#9"));
        assertTrue(summary.contains("handle_24 50607080"));
        assertTrue(summary.contains("engine_434 90A0B0C0"));
        assertTrue(summary.contains("position 12.5000 -4.2500 0.5000"));
        assertTrue(summary.contains("color FF25AFC4"));
        assertTrue(summary.contains("reaction4D8 3"));
        assertTrue(summary.contains("steering4AC -0.7500"));
    }

    @Test
    public void payloadsAreClonedBeforePublication() {
        int[] fields = validFields();
        float[] frame = validFrame();
        PacketAttackShadowSnapshot snapshot =
                PacketAttackShadowSnapshot.fromPublish(fields, frame, 1);
        assertNotNull(snapshot);

        fields[PacketAttackShadowSnapshot.TRAIL_INDEX_4F0] = 1;
        frame[PacketAttackShadowSnapshot.FLOAT_POSITION_X] = 999.0f;
        frame[PacketAttackShadowSnapshot.FLOAT_TRAIL_START] = 999.0f;

        assertEquals(3, snapshot.visibleTrailCount());
        assertEquals(12.5f, snapshot.positionX(), 0.0f);
        assertEquals(100.0f, snapshot.trailX(0), 0.0f);
    }

    @Test
    public void invalidIdentityOrCapacityDropsSample() {
        int[] fields = validFields();
        fields[PacketAttackShadowSnapshot.CLASS_TABLE] = 0;
        assertNull(PacketAttackShadowSnapshot.fromPublish(
                fields, validFrame(), 1));

        fields = validFields();
        fields[PacketAttackShadowSnapshot.TRAIL_CAPACITY_504] = 251;
        assertNull(PacketAttackShadowSnapshot.fromPublish(
                fields, validFrame(), 1));
    }

    @Test
    public void shortPayloadDropsSample() {
        int[] fields = new int[PacketAttackShadowSnapshot.FIELD_COUNT - 1];
        assertNull(PacketAttackShadowSnapshot.fromPublish(
                fields, validFrame(), 1));
        assertNull(PacketAttackShadowSnapshot.fromPublish(
                validFields(),
                new float[PacketAttackShadowSnapshot.FLOAT_COUNT - 1],
                1));
    }

    @Test
    public void derivedPresenterValuesAreBounded() {
        int[] fields = validFields();
        float[] frame = validFrame();
        fields[PacketAttackShadowSnapshot.COURSE_4DC] = 9;
        frame[PacketAttackShadowSnapshot.FLOAT_STEERING] = 3.5f;

        PacketAttackShadowSnapshot high =
                PacketAttackShadowSnapshot.fromPublish(fields, frame, 1);
        assertNotNull(high);
        assertEquals(1.0f, high.normalizedSteering(), 0.0f);
        assertEquals(4, high.boundedCoursePhase());
        assertEquals(10, high.resource(0));

        frame[PacketAttackShadowSnapshot.FLOAT_STEERING] = Float.NaN;
        assertNull(PacketAttackShadowSnapshot.fromPublish(fields, frame, 2));
    }
}
