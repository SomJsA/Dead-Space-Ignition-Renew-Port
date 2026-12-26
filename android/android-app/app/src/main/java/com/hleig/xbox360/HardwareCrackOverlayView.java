package com.hleig.xbox360;

import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewTreeObserver;

import java.util.Arrays;

/** Displays a read-only Hardware Crack guest snapshot. */
final class HardwareCrackOverlayView extends View {
    private final boolean diagnostic;
    private final HardwareCrackBoardRenderer boardRenderer;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coordinatePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cellStatePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideStaleSnapshot = this::clearSnapshot;
    private final RectF cell = new RectF();
    private Drawing currentDraw;
    private BoardLayer boardLayer;

    private static final class Drawing {
        final HardwareCrackPresentation.Frame frame;
        boolean recorded;

        Drawing(HardwareCrackPresentation.Frame frame) {
            this.frame = frame;
        }
    }

    @TargetApi(Build.VERSION_CODES.Q)
    private final class BoardLayer {
        private final RenderNode node = new RenderNode("Hardware Crack board");
        private HardwareCrackSnapshot tiles;

        void draw(Canvas canvas, HardwareCrackSnapshot snapshot, float left, float top, float cellSize) {
            int width = getWidth();
            int height = getHeight();
            if (tiles == null || !node.hasDisplayList() || node.getWidth() != width || node.getHeight() != height
                    || tiles.width != snapshot.width || tiles.height != snapshot.height
                    || tiles.player != snapshot.player || !Arrays.equals(tiles.cellTypes, snapshot.cellTypes)
                    || !Arrays.equals(tiles.cellOwners, snapshot.cellOwners)) {
                node.setPosition(0, 0, width, height);
                Canvas recording = node.beginRecording(width, height);
                try {
                    drawBoard(recording, snapshot, left, top, cellSize);
                } finally {
                    node.endRecording();
                }
                tiles = snapshot;
            }
            canvas.drawRenderNode(node);
        }
    }

    HardwareCrackOverlayView(Context context) {
        super(context);
        boardRenderer = new HardwareCrackBoardRenderer(context.getAssets());
        diagnostic = !context.getPackageName().endsWith(".perflab")
                || LauncherPreferences.diagnosticOverlayEnabled(context);
        setClickable(false);
        setFocusable(false);
        setVisibility(View.GONE);
        paint.setStyle(Paint.Style.FILL);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(28.0f);
        coordinatePaint.setColor(Color.argb(220, 225, 250, 255));
        coordinatePaint.setTextAlign(Paint.Align.LEFT);
        cellStatePaint.setTextAlign(Paint.Align.CENTER);
    }

    void updateSnapshot(HardwareCrackPresentation.Frame frame) {
        Drawing draw = new Drawing(frame);
        currentDraw = draw;
        if (getVisibility() != View.VISIBLE) {
            setVisibility(View.VISIBLE);
        }
        mainHandler.removeCallbacks(hideStaleSnapshot);
        mainHandler.postAtTime(hideStaleSnapshot, frame.expiresAtMillis);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isHardwareAccelerated()) {
            ViewTreeObserver observer = getViewTreeObserver();
            if (observer.isAlive()) {
                observer.registerFrameCommitCallback(() -> {
                    if (draw.recorded) {
                        HostSceneBridge.onHardwareCrackFrameCommitted(this, frame);
                    }
                });
            }
        }
        invalidate();
    }

    void clearRevokedSnapshot() {
        Drawing draw = currentDraw;
        if (draw != null && !HostSceneBridge.isLiveHardwareCrack(this, draw.frame)) {
            clearSnapshot();
        }
    }

    void clearSnapshot() {
        mainHandler.removeCallbacks(hideStaleSnapshot);
        Drawing draw = currentDraw;
        currentDraw = null;
        boardLayer = null;
        boardRenderer.clear();
        setVisibility(View.GONE);
        if (draw != null) {
            Log.i("HLEIG-HWC-VIEW", "hidden ticket=" + draw.frame.ticket);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Drawing draw = currentDraw;
        if (draw == null || !HostSceneBridge.isLiveHardwareCrack(this, draw.frame)
                || getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        boolean originalScene = boardRenderer.canDrawOriginalScene(draw.frame.snapshot);
        if (boardRenderer.hasOriginalSceneAssets() && !originalScene) {
            return;
        }
        if (diagnostic && !originalScene) {
            canvas.drawColor(Color.argb(84, 4, 10, 14));
            drawDiagnostic(canvas, draw.frame.snapshot);
        } else if (!boardRenderer.draw(canvas, draw.frame.snapshot, getWidth(), getHeight())) {
            return;
        }
        if (canvas.isHardwareAccelerated()) {
            draw.recorded = true;
        }
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        boardRenderer.resize(width, height);
    }

    private void drawDiagnostic(Canvas canvas, HardwareCrackSnapshot current) {
        float availableWidth = getWidth() * 0.72f;
        float availableHeight = getHeight() * 0.72f;
        float cellSize = Math.min(
                availableWidth / current.width, availableHeight / current.height);
        float boardWidth = cellSize * current.width;
        float boardHeight = cellSize * current.height;
        float left = (getWidth() - boardWidth) * 0.5f;
        float top = (getHeight() - boardHeight) * 0.5f;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && canvas.isHardwareAccelerated()) {
            if (boardLayer == null) {
                boardLayer = new BoardLayer();
            }
            boardLayer.draw(canvas, current, left, top, cellSize);
        } else {
            drawBoard(canvas, current, left, top, cellSize);
        }
        cellStatePaint.setTextSize(cellSize * 0.29f);
        cellStatePaint.setStrokeWidth(Math.max(1.0f, cellSize * 0.04f));
        for (int row = 0; row < current.height; ++row) {
            for (int column = 0; column < current.width; ++column) {
                drawCellState(canvas, current, row * current.width + column,
                        left + (column + 0.5f) * cellSize, top + (row + 0.5f) * cellSize, cellSize);
            }
        }
        if (current.cursorColumn >= 0 && current.cursorRow >= 0) {
            float cursorLeft = left + current.cursorColumn * cellSize;
            float cursorTop = top + current.cursorRow * cellSize;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.0f, cellSize * 0.06f));
            paint.setColor(Color.WHITE);
            float inset = cellSize * 0.07f;
            canvas.drawRect(cursorLeft + inset, cursorTop + inset,
                    cursorLeft + cellSize - inset, cursorTop + cellSize - inset, paint);
        }
        String identity = "HWC g" + current.generation
                + " s" + current.sequence
                + " " + current.width + "x" + current.height
                + " P" + current.player
                + " u" + current.updateCount
                + " e" + current.guestUpdateEpoch
                + " id" + Integer.toHexString(current.identityFlags);
        canvas.drawText(identity, 20.0f, 36.0f, textPaint);
    }

    private void drawBoard(Canvas canvas, HardwareCrackSnapshot current, float left, float top, float cellSize) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(8, 23, 31));
        canvas.drawRect(
                left - cellSize * 0.35f,
                top - cellSize * 0.35f,
                left + current.width * cellSize + cellSize * 0.35f,
                top + current.height * cellSize + cellSize * 0.35f,
                paint);

        paint.setStrokeWidth(Math.max(1.0f, cellSize * 0.06f));
        coordinatePaint.setTextSize(Math.max(10.0f, cellSize * 0.18f));
        for (int row = 0; row < current.height; ++row) {
            for (int column = 0; column < current.width; ++column) {
                int index = row * current.width + column;
                cell.set(
                        left + column * cellSize + 1.0f,
                        top + row * cellSize + 1.0f,
                        left + (column + 1) * cellSize - 1.0f,
                        top + (row + 1) * cellSize - 1.0f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(cellColor(
                        current,
                        current.cellTypes[index],
                        current.cellOwners[index]));
                canvas.drawRoundRect(cell, cellSize * 0.12f, cellSize * 0.12f, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(Color.argb(130, 180, 225, 235));
                canvas.drawRoundRect(cell, cellSize * 0.12f, cellSize * 0.12f, paint);
                if (cellSize >= 24.0f) {
                    canvas.drawText(
                            column + "," + row,
                            cell.left + cellSize * 0.08f,
                            cell.top + cellSize * 0.24f,
                            coordinatePaint);
                }
            }
        }
    }

    private void drawCellState(Canvas canvas, HardwareCrackSnapshot current, int index,
            float centerX, float centerY, float cellSize) {
        float angle = current.mirrorAngleRadians(index);
        if (Float.isFinite(angle)) {
            int degrees = Math.floorMod((int) Math.round(Math.toDegrees(angle) % 360.0), 360);
            cellStatePaint.setStyle(Paint.Style.FILL);
            cellStatePaint.setColor(Color.WHITE);
            canvas.drawText(degrees + "°", centerX, centerY + cellSize * 0.20f,
                    cellStatePaint);
        } else if (current.hasReceiverState(index)) {
            boolean active = current.isActiveReceiver(index);
            cellStatePaint.setStyle(active ? Paint.Style.FILL : Paint.Style.STROKE);
            cellStatePaint.setColor(active ? Color.rgb(181, 255, 112) : Color.WHITE);
            canvas.drawCircle(centerX, centerY + cellSize * 0.08f, cellSize * 0.15f,
                    cellStatePaint);
        }
    }

    private int cellColor(HardwareCrackSnapshot current, int type, int owner) {
        if (type == 0) {
            return Color.rgb(15, 37, 45);
        }
        if (owner == current.player) {
            return Color.rgb(46, 196, 182);
        }
        if (owner == 1) {
            return Color.rgb(255, 159, 28);
        }
        if (owner == 0) {
            return Color.rgb(231, 29, 54);
        }
        return Color.rgb(132, 204, 22);
    }
}
