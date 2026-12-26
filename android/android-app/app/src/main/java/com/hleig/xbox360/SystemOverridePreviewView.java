package com.hleig.xbox360;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Build;
import android.util.Log;
import android.view.View;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

/** Stock rendering stays active during this internal Map 1 comparison. */
final class SystemOverridePreviewView extends View {
    private static final String TAG = "HLEIG-SO-PREVIEW";
    private static final int BACKGROUND = 0xff111b24;
    private static final int TEXT = 0xffe8f1ee;
    private static final int FIRST_PAD = 0xff9fd28a;
    private static final int SECOND_PAD = 0xfff0b781;
    private static final float HEX_WIDTH = (float) Math.sqrt(3);
    private static final int[] ACTOR_COLORS = {0xfffad778, 0xfff88e7d, 0xff80c7fb, 0xffcdaef7,
            0xffa4df88, 0xfff3a8dd, 0xff91e4d0, 0xffdce881};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tile = new Path();
    private final AtomicReference<SystemOverridePreviewSnapshot> pending = new AtomicReference<>();
    private final Runnable expire = this::clear;
    private SystemOverridePreviewSnapshot snapshot;
    private SystemOverridePreviewSnapshot cachedTiles;
    private Bitmap board;
    private float tileRadius;
    private float boardOriginX;
    private float boardOriginY;
    private int statusOutcome;
    private int statusSeconds = -1;
    private String status = "";
    private int lastLogged = -120;
    private int rasterizations;
    private volatile boolean active;

    SystemOverridePreviewView(Context context) {
        super(context);
        setVisibility(INVISIBLE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        for (int i = 0; i < 6; i++) {
            double angle = (i * 60 - 90) * Math.PI / 180;
            float x = (float) Math.cos(angle) * 0.90f;
            float y = (float) Math.sin(angle) * 0.90f;
            if (i == 0) tile.moveTo(x, y); else tile.lineTo(x, y);
        }
        tile.close();
    }

    void setActive(boolean value) {
        active = value;
        if (!active) clear();
    }

    void offer(SystemOverridePreviewSnapshot candidate) {
        if (active && pending.getAndSet(candidate) == null) post(this::consume);
    }

    private void consume() {
        SystemOverridePreviewSnapshot next = pending.getAndSet(null);
        if (!active || next == null) return;
        if (snapshot != null && next.step <= snapshot.step) return;
        snapshot = next;
        setVisibility(VISIBLE);
        postInvalidateOnAnimation();
        removeCallbacks(expire);
        postDelayed(expire, next.outcome == 1 ? 2200 : 4500);
    }

    private void clear() {
        pending.set(null);
        removeCallbacks(expire);
        snapshot = null;
        setVisibility(INVISIBLE);
    }

    @Override protected void onDetachedFromWindow() {
        setActive(false);
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        board = null;
        cachedTiles = null;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        SystemOverridePreviewSnapshot current = snapshot;
        int width = getWidth();
        int height = getHeight();
        if (current == null || width <= 0 || height < 4) return;
        int boardHeight = height * 4 / 5;
        if (board == null) board = Bitmap.createBitmap(width, boardHeight, Bitmap.Config.ARGB_8888);
        if (cachedTiles == null || !cachedTiles.sameTiles(current)) {
            drawBoard(new Canvas(board), current);
            cachedTiles = current;
            rasterizations++;
        }
        canvas.drawColor(BACKGROUND);
        canvas.drawBitmap(board, 0, 0, null);
        drawActors(canvas, current);
        paint.setColor(TEXT);
        float hudHeight = height - boardHeight;
        paint.setTextSize(hudHeight * .48f);
        if (statusOutcome != current.outcome || statusSeconds != current.secondsLeft) {
            statusOutcome = current.outcome;
            statusSeconds = current.secondsLeft;
            status = current.outcome == 1
                    ? String.format(Locale.ROOT, "%d:%02d", current.secondsLeft / 60, current.secondsLeft % 60)
                    : current.outcome == 2 ? "P1 ✓" : "P2 ✓";
        }
        canvas.drawText(status, (width - paint.measureText(status)) * .5f, boardHeight + hudHeight * .67f, paint);
        drawPad(canvas, current, 0, width * .23f, boardHeight + hudHeight * .5f, hudHeight * .32f, FIRST_PAD);
        drawPad(canvas, current, 1, width * .77f, boardHeight + hudHeight * .5f, hudHeight * .32f, SECOND_PAD);
        if (current.step - lastLogged >= 120 || current.outcome != 1 && current.step != lastLogged) {
            lastLogged = current.step;
            String note = "step=" + current.step + " tiles=" + SystemOverridePreviewSnapshot.TILES +
                    " time=" + current.secondsLeft + " outcome=" + current.outcome + " rasters=" + rasterizations +
                    " actors=" + current.actorCount + " unplaced=" + current.unplacedActors;
            if (Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated()) {
                getViewTreeObserver().registerFrameCommitCallback(() -> Log.i(TAG, "committed " + note));
            } else {
                Log.i(TAG, "drawn " + note);
            }
        }
    }

    private void drawBoard(Canvas canvas, SystemOverridePreviewSnapshot current) {
        canvas.drawColor(BACKGROUND);
        tileRadius = Math.min((board.getWidth() - 8) / (29 * HEX_WIDTH),
                (board.getHeight() - 8) / (2 + 1.5f * (SystemOverridePreviewSnapshot.ROWS - 1)));
        boardOriginX = (board.getWidth() - 28 * HEX_WIDTH * tileRadius) * .5f;
        boardOriginY = (board.getHeight() - 1.5f * (SystemOverridePreviewSnapshot.ROWS - 1) * tileRadius) * .5f;
        int index = 0;
        for (int row = 0; row < SystemOverridePreviewSnapshot.ROWS; row++) {
            for (int column = 0; column < SystemOverridePreviewSnapshot.rowWidth(row); column++) {
                int value = current.tile(index++);
                int flags = value >>> 16;
                if (flags == 0xe0) paint.setColor(SECOND_PAD);
                else if (flags == 0x80) paint.setColor(TEXT);
                else if ((flags & 0x80) != 0) paint.setColor(0xff344652);
                else if ((value & 0xffff) != 0) paint.setColor(0xff75aaa5);
                else paint.setColor(0xff566d78);
                canvas.save();
                canvas.translate(tileX(row, column), tileY(row));
                canvas.scale(tileRadius, tileRadius);
                canvas.drawPath(tile, paint);
                canvas.restore();
            }
        }
    }

    private float tileX(int row, int column) {
        return boardOriginX + (column + .5f * (row & 1)) * HEX_WIDTH * tileRadius;
    }

    private float tileY(int row) {
        return boardOriginY + row * 1.5f * tileRadius;
    }

    private void drawActors(Canvas canvas, SystemOverridePreviewSnapshot current) {
        canvas.save();
        canvas.clipRect(0, 0, board.getWidth(), board.getHeight());
        for (int i = 0; i < current.actorCount; i++) {
            float x = boardOriginX + current.actorGridX(i) * HEX_WIDTH * tileRadius;
            float y = boardOriginY + current.actorGridY(i) * 1.5f * tileRadius;
            if (x < -tileRadius || x > board.getWidth() + tileRadius ||
                    y < -tileRadius || y > board.getHeight() + tileRadius) continue;
            paint.setColor(BACKGROUND);
            canvas.drawCircle(x, y, .77f * tileRadius, paint);
            paint.setColor(ACTOR_COLORS[current.actorGroup(i)]);
            canvas.drawCircle(x, y, .62f * tileRadius, paint);
        }
        canvas.restore();
    }

    private void drawPad(Canvas canvas, SystemOverridePreviewSnapshot current, int seat,
                         float x, float y, float radius, int color) {
        paint.setColor(current.buttons(seat) == 0 ? 0xff344652 : color);
        canvas.drawCircle(x, y, radius, paint);
        paint.setColor(current.buttons(seat) == 0 ? color : BACKGROUND);
        canvas.drawCircle(x + current.stick(seat, false) * radius * .6f,
                y - current.stick(seat, true) * radius * .6f, radius * .30f, paint);
    }
}
