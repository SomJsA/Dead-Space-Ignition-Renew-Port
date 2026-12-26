package com.hleig.xbox360;

import java.nio.ByteBuffer;

/** A Map 1 checkpoint and the paired controller packets applied to that step. */
final class SystemOverridePreviewSnapshot {
    static final int ROWS = 28;
    static final int TILES = 798;
    private static final int HEADER = 40;
    private static final int PAD_BYTES = 12;
    private static final int BOARD_BYTES = HEADER + 3 * TILES + 28;
    private static final int ACTOR_HEADER = 8;
    private static final int ACTOR_BYTES = 20;
    private static final float ROW_SPACING = (float) (Math.sqrt(3) / 2);
    private static final float ROW_ORIGIN = (float) (1 / Math.sqrt(3));

    final int step;
    final int secondsLeft;
    final int outcome;
    final int actorCount;
    final int unplacedActors;
    private final byte[] board;
    private final byte[] pads;
    private final ByteBuffer data;
    private final boolean continuousActors;

    private SystemOverridePreviewSnapshot(int step, int secondsLeft, int outcome,
                                          byte[] board, byte[] pads, int actorCount, int unplacedActors,
                                          ByteBuffer data, boolean continuousActors) {
        this.step = step;
        this.secondsLeft = secondsLeft;
        this.outcome = outcome;
        this.board = board;
        this.pads = pads;
        this.actorCount = actorCount;
        this.unplacedActors = unplacedActors;
        this.data = data;
        this.continuousActors = continuousActors;
    }

    static SystemOverridePreviewSnapshot read(byte[] board, byte[] pads, int step) {
        if (board == null || board.length < BOARD_BYTES || pads == null ||
                pads.length != 2 * PAD_BYTES || step < 0) return null;
        ByteBuffer data = ByteBuffer.wrap(board);
        if (data.getInt(0) != 0x4f565231 || data.getShort(4) != 0x0100 ||
                data.getShort(6) != TILES) return null;
        float limit = data.getFloat(8);
        float elapsed = data.getFloat(12);
        int outcome = data.getInt(16);
        if (!Float.isFinite(limit) || !Float.isFinite(elapsed) || limit <= 0 || elapsed < 0 ||
                outcome < 1 || outcome > 3) return null;
        int actors = -1;
        int unplaced = 0;
        boolean continuous = false;
        if (board.length != BOARD_BYTES) {
            if (board.length < BOARD_BYTES + ACTOR_HEADER) return null;
            int format = data.getInt(BOARD_BYTES);
            continuous = format == 0x41435432;
            if (!continuous && format != 0x41435431) return null;
            actors = data.getShort(BOARD_BYTES + 4) & 0xffff;
            unplaced = data.getShort(BOARD_BYTES + 6) & 0xffff;
            int total = continuous ? actors : actors + unplaced;
            if (total > 1024 || unplaced > total ||
                    board.length != BOARD_BYTES + ACTOR_HEADER + ACTOR_BYTES * actors) return null;
            int outside = 0;
            for (int i = 0; i < actors; i++) {
                int offset = actorOffset(i);
                int row = board[offset + 2] & 255;
                int column = board[offset + 3] & 255;
                int placement = board[offset + 1] & 255;
                if ((board[offset] & 255) >= 8 || placement > (continuous ? 1 : 0)) return null;
                if (placement == 1) {
                    if (row != 255 || column != 255) return null;
                    outside++;
                } else if (row >= ROWS || column >= rowWidth(row)) {
                    return null;
                }
                if (continuous && (!Float.isFinite(data.getFloat(offset + 8)) ||
                        !Float.isFinite(data.getFloat(offset + 12)))) return null;
            }
            if (continuous && outside != unplaced) return null;
        }
        return new SystemOverridePreviewSnapshot(step, (int) Math.ceil(Math.max(0, limit - elapsed)),
                outcome, board, pads, actors, unplaced, data, continuous);
    }

    private static int actorOffset(int index) {
        return BOARD_BYTES + ACTOR_HEADER + ACTOR_BYTES * index;
    }

    int actorGroup(int index) { return board[actorOffset(index)] & 255; }
    int actorRow(int index) { return board[actorOffset(index) + 2] & 255; }
    int actorColumn(int index) { return board[actorOffset(index) + 3] & 255; }

    float actorGridX(int index) {
        return continuousActors ? data.getFloat(actorOffset(index) + 12) - .5f
                : actorColumn(index) + .5f * (actorRow(index) & 1);
    }

    float actorGridY(int index) {
        return continuousActors ? (data.getFloat(actorOffset(index) + 8) - ROW_ORIGIN) / ROW_SPACING
                : actorRow(index);
    }

    static int rowWidth(int row) {
        return 29 - (row & 1);
    }

    int tile(int index) {
        return ((board[HEADER + 2 * TILES + index] & 255) << 16) |
                ((board[HEADER + TILES + index] & 255) << 8) | (board[HEADER + index] & 255);
    }

    boolean sameTiles(SystemOverridePreviewSnapshot other) {
        for (int index = HEADER, end = HEADER + 3 * TILES; index < end; index++) {
            if (board[index] != other.board[index]) return false;
        }
        return true;
    }

    int buttons(int seat) {
        int offset = seat * PAD_BYTES;
        return ((pads[offset] & 255) << 8) | (pads[offset + 1] & 255);
    }

    float stick(int seat, boolean vertical) {
        int offset = seat * PAD_BYTES + (vertical ? 6 : 4);
        return (short) ((pads[offset] << 8) | (pads[offset + 1] & 255)) / 32768f;
    }
}
