package com.hleig.xbox360;

import java.util.Arrays;

/** Immutable, host-owned Hardware Crack probe snapshot. No guest pointer crosses JNI. */
final class HardwareCrackSnapshot {
    private static final int FIELD_COUNT = 13;
    private static final int CURSOR_SCHEMA_VERSION = 3;
    private static final int CURSOR_FIELD_COUNT = 15;
    private static final int CELL_PRESENTATION_SCHEMA_VERSION = 4;
    private static final int TOOL_PRESENTATION_SCHEMA_VERSION = 5;
    private static final int BEAM_PRESENTATION_SCHEMA_VERSION = 6;
    static final int BEAM_COUNT = 2;
    static final int POINTS_PER_LEG = 4;
    private static final int MAX_BEAM_LEGS = 24;
    static final int TOOLS_PER_PLAYER = 3;
    private static final int TOOL_FIELDS = 3;
    private static final int TOOL_FIELD_COUNT = 2 * TOOLS_PER_PLAYER * TOOL_FIELDS;
    private static final int FLOAT_COUNT = 2;
    private static final int FLAGS_PER_CELL = 4;

    final int schemaVersion;
    final int generation;
    final int sequence;
    final int scene;
    final int owner;
    final int width;
    final int height;
    final int player;
    final int latch;
    final int updateCount;
    final int levelContainer;
    final int guestUpdateEpoch;
    final int identityFlags;
    final int cursorColumn;
    final int cursorRow;
    final float latchTimer;
    final float sceneTimer;
    final long pathHash;
    final String path;
    final int[] cellTypes;
    final int[] cellOwners;
    final int[] cellFlags;
    private final float[] mirrorAngles;
    private final int[] cellActiveStates;
    private final int[] toolSlots;
    private final float[] beamLegs;
    private final int greenBeamLegs;

    private HardwareCrackSnapshot(
            int[] fields,
            float[] floats,
            int[] cellTypes,
            int[] cellOwners,
            int[] cellFlags,
            long pathHash,
            String path) {
        schemaVersion = fields[0];
        generation = fields[1];
        sequence = fields[2];
        scene = fields[3];
        owner = fields[4];
        width = fields[5];
        height = fields[6];
        player = fields[7];
        latch = fields[8];
        updateCount = fields[9];
        levelContainer = fields[10];
        guestUpdateEpoch = fields[11];
        identityFlags = fields[12];
        int column = schemaVersion >= CURSOR_SCHEMA_VERSION ? fields[13] : -1;
        int row = schemaVersion >= CURSOR_SCHEMA_VERSION ? fields[14] : -1;
        boolean cursorValid = column >= 0 && column < width && row >= 0 && row < height;
        cursorColumn = cursorValid ? column : -1;
        cursorRow = cursorValid ? row : -1;
        latchTimer = floats[0];
        sceneTimer = floats[1];
        this.pathHash = pathHash;
        this.path = path;
        int cellCount = width * height;
        int legacyFlagCount = cellCount * FLAGS_PER_CELL;
        this.cellTypes = Arrays.copyOf(cellTypes, cellCount);
        this.cellOwners = Arrays.copyOf(cellOwners, cellCount);
        this.cellFlags = Arrays.copyOf(cellFlags, legacyFlagCount);
        boolean hasCellPresentation = schemaVersion >= CELL_PRESENTATION_SCHEMA_VERSION;
        mirrorAngles = hasCellPresentation
                ? Arrays.copyOfRange(floats, FLOAT_COUNT, FLOAT_COUNT + cellCount) : null;
        cellActiveStates = hasCellPresentation
                ? Arrays.copyOfRange(cellFlags, legacyFlagCount, legacyFlagCount + cellCount) : null;
        toolSlots = schemaVersion >= TOOL_PRESENTATION_SCHEMA_VERSION
                ? Arrays.copyOfRange(fields, CURSOR_FIELD_COUNT, CURSOR_FIELD_COUNT + TOOL_FIELD_COUNT) : null;
        boolean hasBeams = schemaVersion == BEAM_PRESENTATION_SCHEMA_VERSION;
        greenBeamLegs = hasBeams ? fields[CURSOR_FIELD_COUNT + TOOL_FIELD_COUNT] : 0;
        beamLegs = hasBeams ? Arrays.copyOfRange(floats, FLOAT_COUNT + cellCount, floats.length) : null;
    }

    boolean hasBeams() {
        return beamLegs != null;
    }

    int beamLegCount(int color) {
        if (beamLegs == null) return 0;
        return color == 0 ? greenBeamLegs : beamLegs.length / POINTS_PER_LEG - greenBeamLegs;
    }

    float beamCoordinate(int color, int leg, int coordinate) {
        int offset = color == 0 ? 0 : greenBeamLegs;
        return beamLegs[(offset + leg) * POINTS_PER_LEG + coordinate];
    }

    boolean hasToolInventory() {
        return toolSlots != null;
    }

    int availableToolCount(int tool) {
        return toolSlots[(player * TOOLS_PER_PLAYER + tool) * TOOL_FIELDS];
    }

    boolean toolLocked(int tool) {
        return toolSlots[(player * TOOLS_PER_PLAYER + tool) * TOOL_FIELDS + 2] != 0;
    }

    float mirrorAngleRadians(int index) {
        if (mirrorAngles == null || cellTypes[index] != 2) {
            return Float.NaN;
        }
        return mirrorAngles[index];
    }

    boolean hasReceiverState(int index) {
        if (cellActiveStates == null) {
            return false;
        }
        int type = cellTypes[index];
        return type == 4 || type == 5 || type == 6 || type == 13 || type == 14;
    }

    boolean isActiveReceiver(int index) {
        return hasReceiverState(index) && cellActiveStates[index] != 0;
    }

    static HardwareCrackSnapshot fromPublish(
            int[] fields,
            float[] floats,
            int[] cellTypes,
            int[] cellOwners,
            int[] cellFlags,
            long pathHash,
            String path) {
        if (fields == null || fields.length < FIELD_COUNT
                || (fields[0] >= CURSOR_SCHEMA_VERSION && fields.length < CURSOR_FIELD_COUNT)
                || floats == null || floats.length < FLOAT_COUNT
                || cellTypes == null || cellOwners == null || cellFlags == null
                || path == null) {
            return null;
        }
        int width = fields[5];
        int height = fields[6];
        int cellCount = width * height;
        if (fields[0] <= 0 || fields[0] > BEAM_PRESENTATION_SCHEMA_VERSION || fields[1] <= 0
                || width <= 0 || height <= 0
                || width > 20 || height > 20
                || cellTypes.length < cellCount
                || cellOwners.length < cellCount
                || cellFlags.length < cellCount * FLAGS_PER_CELL) {
            return null;
        }
        if (fields[0] >= CELL_PRESENTATION_SCHEMA_VERSION
                && (floats.length < FLOAT_COUNT + cellCount
                || cellFlags.length < cellCount * (FLAGS_PER_CELL + 1))) {
            return null;
        }
        if (fields[0] >= TOOL_PRESENTATION_SCHEMA_VERSION) {
            if (fields.length < CURSOR_FIELD_COUNT + TOOL_FIELD_COUNT
                    || fields[7] < 0 || fields[7] > 1 || !Float.isFinite(floats[1]) || floats[1] <= 0.0f) {
                return null;
            }
            for (int offset = CURSOR_FIELD_COUNT; offset < CURSOR_FIELD_COUNT + TOOL_FIELD_COUNT;
                    offset += TOOL_FIELDS) {
                if (fields[offset] < 0 || fields[offset + 1] < fields[offset]
                        || fields[offset + 2] < 0 || fields[offset + 2] > 1) {
                    return null;
                }
            }
        }
        if (fields[0] == BEAM_PRESENTATION_SCHEMA_VERSION
                && !validBeams(fields, floats, cellCount, Math.max(width, height))) {
            return null;
        }
        return new HardwareCrackSnapshot(fields, floats, cellTypes, cellOwners, cellFlags,
                pathHash, path);
    }

    private static boolean validBeams(int[] fields, float[] floats, int cellCount, int gridExtent) {
        int beamOffset = CURSOR_FIELD_COUNT + TOOL_FIELD_COUNT;
        if (fields.length != beamOffset + BEAM_COUNT) return false;
        int green = fields[beamOffset];
        int red = fields[beamOffset + 1];
        if (green <= 0 || green > MAX_BEAM_LEGS || red <= 0 || red > MAX_BEAM_LEGS) return false;
        int start = FLOAT_COUNT + cellCount;
        if (floats.length != start + (green + red) * POINTS_PER_LEG) return false;
        for (int index = start; index < floats.length; ++index) {
            if (!Float.isFinite(floats[index]) || Math.abs(floats[index]) > gridExtent * 4.0f) {
                return false;
            }
        }
        return true;
    }
}
