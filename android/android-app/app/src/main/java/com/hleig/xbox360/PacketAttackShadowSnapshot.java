package com.hleig.xbox360;

import java.util.Locale;

/** Immutable read-only Packet Attack frame copied from the guest update thread. */
final class PacketAttackShadowSnapshot {
    static final int FIELD_COUNT = 25;
    static final int FLOAT_COUNT = 4 + 250 * 2;
    static final int TRAIL_CAPACITY = 250;

    static final int SCENE = 0;
    static final int HANDLE_24 = 1;
    static final int REACTION_4D8 = 2;
    static final int COURSE_4DC = 3;
    static final int EVENT_MODE_4E4 = 4;
    static final int CACHED_HANDLE_4E8 = 5;
    static final int PLAYER_SLOT_4D0 = 6;
    static final int RESOURCE_CE0 = 7;
    static final int RESOURCE_CE4 = 8;
    static final int RESOURCE_CE8 = 9;
    static final int ENGINE_434 = 10;
    static final int ENGINE_OFFSET_71DC = 11;
    static final int ENGINE_OFFSET_7A0C = 12;
    static final int CLASS_TABLE = 13;
    static final int TRAIL_FLAG_4EC = 14;
    static final int TRAIL_INDEX_4F0 = 15;
    static final int TRAIL_GAP_A_4F4 = 16;
    static final int TRAIL_GAP_B_4F8 = 17;
    static final int TRAIL_CAPACITY_504 = 18;
    static final int STYLE_478 = 19;
    static final int PACKED_COLOR_4CC = 20;
    static final int PATH_ACTIVE_D38 = 21;
    static final int PATH_LOOKUP_D3C = 22;
    static final int PATH_LOOKUP_D40 = 23;
    static final int ANIMATION_TICK_D44 = 24;

    static final int FLOAT_STEERING = 0;
    static final int FLOAT_POSITION_X = 1;
    static final int FLOAT_POSITION_Y = 2;
    static final int FLOAT_POSITION_Z = 3;
    static final int FLOAT_TRAIL_START = 4;

    final long sequence;
    final int[] fields;
    final float[] frame;
    final float steering;

    private PacketAttackShadowSnapshot(
            long sequence, int[] fields, float[] frame) {
        this.sequence = sequence;
        this.fields = fields;
        this.frame = frame;
        this.steering = frame[FLOAT_STEERING];
    }

    static PacketAttackShadowSnapshot fromPublish(
            int[] fields, float[] frame, long sequence) {
        if (sequence <= 0 || fields == null || fields.length < FIELD_COUNT
                || frame == null || frame.length < FLOAT_COUNT
                || fields[SCENE] == 0 || fields[HANDLE_24] == 0
                || fields[ENGINE_434] == 0
                || !isSupportedClassTable(fields[CLASS_TABLE])
                || fields[TRAIL_CAPACITY_504] <= 0
                || fields[TRAIL_CAPACITY_504] > TRAIL_CAPACITY
                || fields[STYLE_478] < 0 || fields[STYLE_478] > 5
                || !Float.isFinite(frame[FLOAT_STEERING])
                || !Float.isFinite(frame[FLOAT_POSITION_X])
                || !Float.isFinite(frame[FLOAT_POSITION_Y])
                || !Float.isFinite(frame[FLOAT_POSITION_Z])) {
            return null;
        }
        return new PacketAttackShadowSnapshot(
                sequence, fields.clone(), frame.clone());
    }

    private static boolean isSupportedClassTable(int value) {
        return value == 0x820E81E0
                || value == 0x820E8220
                || value == 0x820E8260
                || value == 0x820E82A0;
    }

    String summary() {
        return String.format(
                Locale.US,
                "PKT SHADOW #%d\n"
                        + "scene %08X class %08X handle_24 %08X\n"
                        + "position %.4f %.4f %.4f\n"
                        + "trail %d/%d flag %d gaps %d %d\n"
                        + "style %d color %08X path %d lookup %d %d tick %d\n"
                        + "reaction4D8 %d  phase4DC %d  event4E4 %d  cached4E8 %d\n"
                        + "player4D0 %d  steering4AC %.4f\n"
                        + "CE0 %d  CE4 %d  CE8 %d\n"
                        + "engine_434 %08X  +71DC %d  +7A0C %d",
                sequence,
                fields[SCENE],
                fields[CLASS_TABLE],
                fields[HANDLE_24],
                positionX(),
                positionY(),
                positionZ(),
                visibleTrailCount(),
                fields[TRAIL_CAPACITY_504],
                fields[TRAIL_FLAG_4EC],
                fields[TRAIL_GAP_A_4F4],
                fields[TRAIL_GAP_B_4F8],
                fields[STYLE_478],
                fields[PACKED_COLOR_4CC],
                fields[PATH_ACTIVE_D38],
                fields[PATH_LOOKUP_D3C],
                fields[PATH_LOOKUP_D40],
                fields[ANIMATION_TICK_D44],
                fields[REACTION_4D8],
                fields[COURSE_4DC],
                fields[EVENT_MODE_4E4],
                fields[CACHED_HANDLE_4E8],
                fields[PLAYER_SLOT_4D0],
                steering,
                fields[RESOURCE_CE0],
                fields[RESOURCE_CE4],
                fields[RESOURCE_CE8],
                fields[ENGINE_434],
                fields[ENGINE_OFFSET_71DC],
                fields[ENGINE_OFFSET_7A0C]);
    }

    float normalizedSteering() {
        if (!Float.isFinite(steering)) {
            return 0.0f;
        }
        return Math.max(-1.0f, Math.min(1.0f, steering));
    }

    int boundedCoursePhase() {
        return Math.max(0, Math.min(4, fields[COURSE_4DC]));
    }

    int resource(int index) {
        if (index == 0) {
            return fields[RESOURCE_CE0];
        }
        if (index == 1) {
            return fields[RESOURCE_CE4];
        }
        if (index == 2) {
            return fields[RESOURCE_CE8];
        }
        throw new IllegalArgumentException("resource index");
    }

    float positionX() {
        return frame[FLOAT_POSITION_X];
    }

    float positionY() {
        return frame[FLOAT_POSITION_Y];
    }

    float positionZ() {
        return frame[FLOAT_POSITION_Z];
    }

    float trailX(int index) {
        return frame[FLOAT_TRAIL_START + index * 2];
    }

    float trailY(int index) {
        return frame[FLOAT_TRAIL_START + index * 2 + 1];
    }

    int visibleTrailCount() {
        int capacity = Math.max(
                0,
                Math.min(
                        TRAIL_CAPACITY,
                        fields[TRAIL_CAPACITY_504]));
        int index = fields[TRAIL_INDEX_4F0];
        if (index < 0 || index > capacity) {
            index = capacity;
        }
        if (index == 0 && fields[TRAIL_FLAG_4EC] != 0) {
            return capacity;
        }
        return index;
    }
}
