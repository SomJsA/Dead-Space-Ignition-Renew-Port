package com.hleig.xbox360;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * Read-only Packet Attack presenter. The guest board remains visible and
 * authoritative while this view overlays the copied trail ring and pose.
 */
final class PacketAttackShadowOverlayView extends View {
    private static final long STALE_AFTER_MS = 1800;
    private static final int[] STYLE_COLORS = {
            Color.rgb(64, 188, 255),
            Color.rgb(82, 220, 155),
            Color.rgb(255, 205, 92),
            Color.rgb(235, 242, 245),
            Color.rgb(255, 104, 104),
            Color.rgb(221, 118, 232),
    };

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mono = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF panel = new RectF();
    private final RectF board = new RectF();
    private final Path trailPath = new Path();
    private final Path marker = new Path();
    private final Runnable stale = this::hideWhenStale;

    private PacketAttackShadowSnapshot snapshot;
    private long lastUpdateMs;
    private long lastSequence;

    PacketAttackShadowOverlayView(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        setFocusableInTouchMode(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setVisibility(GONE);
        text.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        mono.setTypeface(Typeface.MONOSPACE);
        stroke.setStyle(Paint.Style.STROKE);
        fill.setStyle(Paint.Style.FILL);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }

    void updateSnapshot(PacketAttackShadowSnapshot next) {
        if (next == null || next.sequence <= lastSequence) {
            return;
        }
        snapshot = next;
        lastSequence = next.sequence;
        lastUpdateMs = SystemClock.elapsedRealtime();
        setContentDescription(next.summary());
        removeCallbacks(stale);
        if (getVisibility() != VISIBLE) {
            setVisibility(VISIBLE);
        }
        invalidate();
        postDelayed(stale, STALE_AFTER_MS + 250);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(stale);
        super.onDetachedFromWindow();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        return false;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                ? dp(430)
                : MeasureSpec.getSize(widthMeasureSpec);
        int height = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED
                ? dp(268)
                : MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (snapshot == null || getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        drawTrailOverlay(canvas);
        drawDiagnosticPanel(canvas);
    }

    private void drawTrailOverlay(Canvas canvas) {
        float insetX = Math.max(dp(24), getWidth() * 0.035f);
        float insetY = Math.max(dp(30), getHeight() * 0.065f);
        board.set(
                insetX,
                insetY,
                getWidth() - insetX,
                getHeight() - insetY);

        int count = snapshot.visibleTrailCount();
        if (count < 2) {
            return;
        }

        float minX = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        for (int index = 0; index < count; ++index) {
            float x = snapshot.trailX(index);
            float y = snapshot.trailY(index);
            if (!Float.isFinite(x) || !Float.isFinite(y)) {
                continue;
            }
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }
        minX = Math.min(minX, snapshot.positionX());
        maxX = Math.max(maxX, snapshot.positionX());
        minY = Math.min(minY, snapshot.positionY());
        maxY = Math.max(maxY, snapshot.positionY());
        if (!Float.isFinite(minX) || !Float.isFinite(maxX)
                || !Float.isFinite(minY) || !Float.isFinite(maxY)) {
            return;
        }

        float rangeX = Math.max(0.001f, maxX - minX);
        float rangeY = Math.max(0.001f, maxY - minY);
        float usableWidth = board.width() * 0.84f;
        float usableHeight = board.height() * 0.84f;
        float scale = Math.min(usableWidth / rangeX, usableHeight / rangeY);
        float centerX = (minX + maxX) * 0.5f;
        float centerY = (minY + maxY) * 0.5f;

        trailPath.reset();
        boolean started = false;
        for (int index = 0; index < count; ++index) {
            float x = projectX(snapshot.trailX(index), centerX, scale);
            float y = projectY(snapshot.trailY(index), centerY, scale);
            if (!started) {
                trailPath.moveTo(x, y);
                started = true;
            } else {
                trailPath.lineTo(x, y);
            }
        }
        if (!started) {
            return;
        }

        int style = Math.max(
                0,
                Math.min(
                        STYLE_COLORS.length - 1,
                        snapshot.fields[PacketAttackShadowSnapshot.STYLE_478]));
        int styleColor = STYLE_COLORS[style];

        stroke.setPathEffect(null);
        stroke.setStrokeWidth(dp(9));
        stroke.setColor(Color.argb(125, 3, 11, 15));
        canvas.drawPath(trailPath, stroke);

        stroke.setStrokeWidth(dp(3));
        stroke.setColor(styleColor);
        canvas.drawPath(trailPath, stroke);

        stroke.setStrokeWidth(dp(1));
        stroke.setColor(Color.argb(185, 239, 250, 252));
        stroke.setPathEffect(new DashPathEffect(new float[] { dp(7), dp(5) }, 0));
        canvas.drawPath(trailPath, stroke);
        stroke.setPathEffect(null);

        float poseX = projectX(snapshot.positionX(), centerX, scale);
        float poseY = projectY(snapshot.positionY(), centerY, scale);
        drawPoseMarker(canvas, poseX, poseY, styleColor);
        drawBounds(canvas, minX, maxX, minY, maxY, count, styleColor);
    }

    private float projectX(float x, float centerX, float scale) {
        return board.centerX() + (x - centerX) * scale;
    }

    private float projectY(float y, float centerY, float scale) {
        return board.centerY() - (y - centerY) * scale;
    }

    private void drawPoseMarker(Canvas canvas, float x, float y, int color) {
        marker.reset();
        marker.moveTo(x, y - dp(13));
        marker.lineTo(x + dp(9), y);
        marker.lineTo(x, y + dp(13));
        marker.lineTo(x - dp(9), y);
        marker.close();
        fill.setColor(Color.argb(215, 5, 20, 24));
        canvas.drawPath(marker, fill);
        stroke.setStrokeWidth(dp(2));
        stroke.setColor(color);
        canvas.drawPath(marker, stroke);
        fill.setColor(Color.WHITE);
        canvas.drawCircle(x, y, dp(2), fill);
    }

    private void drawBounds(
            Canvas canvas,
            float minX,
            float maxX,
            float minY,
            float maxY,
            int count,
            int color) {
        mono.setTextSize(sp(8));
        mono.setColor(color);
        canvas.drawText(
                String.format(
                        java.util.Locale.US,
                        "HOST RING %d  x %.3f..%.3f  y %.3f..%.3f",
                        count,
                        minX,
                        maxX,
                        minY,
                        maxY),
                board.left,
                Math.max(dp(18), board.top - dp(8)),
                mono);
    }

    private void drawDiagnosticPanel(Canvas canvas) {
        float width = Math.min(dp(485), getWidth() - dp(24));
        float height = Math.min(dp(284), getHeight() - dp(24));
        float left = getWidth() - width - dp(12);
        float top = dp(12);
        panel.set(left, top, left + width, top + height);

        fill.setColor(Color.argb(232, 6, 14, 18));
        canvas.drawRoundRect(panel, dp(6), dp(6), fill);
        stroke.setPathEffect(null);
        stroke.setStrokeWidth(dp(1));
        stroke.setColor(Color.argb(215, 255, 184, 77));
        canvas.drawRoundRect(panel, dp(6), dp(6), stroke);

        float x = panel.left + dp(12);
        float y = panel.top + dp(21);
        text.setColor(Color.rgb(238, 247, 250));
        text.setTextSize(sp(13));
        canvas.drawText("PACKET SHADOW", x, y, text);

        mono.setColor(Color.rgb(255, 190, 92));
        mono.setTextSize(sp(7));
        text.setTextAlign(Paint.Align.RIGHT);
        text.setColor(Color.rgb(255, 190, 92));
        text.setTextSize(sp(7));
        canvas.drawText(
                "READ-ONLY / GUEST ACTIVE",
                panel.right - dp(12),
                y,
                text);
        text.setTextAlign(Paint.Align.LEFT);

        mono.setTextSize(sp(7.5f));
        mono.setColor(Color.rgb(148, 178, 188));
        y += dp(10);
        canvas.drawText(
                String.format(
                        java.util.Locale.US,
                        "#%d  scene %08X  class %08X",
                        snapshot.sequence,
                        snapshot.fields[PacketAttackShadowSnapshot.SCENE],
                        snapshot.fields[PacketAttackShadowSnapshot.CLASS_TABLE]),
                x,
                y,
                mono);

        y += dp(13);
        canvas.drawText(
                String.format(
                        java.util.Locale.US,
                        "pose %.4f %.4f %.4f",
                        snapshot.positionX(),
                        snapshot.positionY(),
                        snapshot.positionZ()),
                x,
                y,
                mono);

        y += dp(13);
        canvas.drawText(
                String.format(
                        java.util.Locale.US,
                        "ring %d/%d flag %d gaps %d %d",
                        snapshot.visibleTrailCount(),
                        snapshot.fields[
                                PacketAttackShadowSnapshot.TRAIL_CAPACITY_504],
                        snapshot.fields[
                                PacketAttackShadowSnapshot.TRAIL_FLAG_4EC],
                        snapshot.fields[
                                PacketAttackShadowSnapshot.TRAIL_GAP_A_4F4],
                        snapshot.fields[
                                PacketAttackShadowSnapshot.TRAIL_GAP_B_4F8]),
                x,
                y,
                mono);

        y += dp(13);
        canvas.drawText(
                String.format(
                        java.util.Locale.US,
                        "style %d color %08X path %d lookup %d %d tick %d",
                        snapshot.fields[PacketAttackShadowSnapshot.STYLE_478],
                        snapshot.fields[
                                PacketAttackShadowSnapshot.PACKED_COLOR_4CC],
                        snapshot.fields[
                                PacketAttackShadowSnapshot.PATH_ACTIVE_D38],
                        snapshot.fields[
                                PacketAttackShadowSnapshot.PATH_LOOKUP_D3C],
                        snapshot.fields[
                                PacketAttackShadowSnapshot.PATH_LOOKUP_D40],
                        snapshot.fields[
                                PacketAttackShadowSnapshot.ANIMATION_TICK_D44]),
                x,
                y,
                mono);

        y += dp(16);
        canvas.drawText(
                "phase " + snapshot.fields[PacketAttackShadowSnapshot.COURSE_4DC]
                        + "  reaction "
                        + snapshot.fields[PacketAttackShadowSnapshot.REACTION_4D8]
                        + "  event "
                        + snapshot.fields[
                                PacketAttackShadowSnapshot.EVENT_MODE_4E4]
                        + "  player "
                        + snapshot.fields[
                                PacketAttackShadowSnapshot.PLAYER_SLOT_4D0],
                x,
                y,
                mono);

        y += dp(13);
        canvas.drawText(
                String.format(
                        java.util.Locale.US,
                        "steer %+.4f  CE %d/%d/%d",
                        snapshot.steering,
                        snapshot.fields[PacketAttackShadowSnapshot.RESOURCE_CE0],
                        snapshot.fields[PacketAttackShadowSnapshot.RESOURCE_CE4],
                        snapshot.fields[PacketAttackShadowSnapshot.RESOURCE_CE8]),
                x,
                y,
                mono);

        y += dp(13);
        mono.setColor(Color.rgb(125, 154, 164));
        canvas.drawText(
                String.format(
                        java.util.Locale.US,
                        "engine %08X  gate %d  mode %d",
                        snapshot.fields[PacketAttackShadowSnapshot.ENGINE_434],
                        snapshot.fields[
                                PacketAttackShadowSnapshot.ENGINE_OFFSET_71DC],
                        snapshot.fields[
                                PacketAttackShadowSnapshot.ENGINE_OFFSET_7A0C]),
                x,
                y,
                mono);
    }

    private void hideWhenStale() {
        if (SystemClock.elapsedRealtime() - lastUpdateMs < STALE_AFTER_MS) {
            postDelayed(stale, STALE_AFTER_MS);
            return;
        }
        snapshot = null;
        setContentDescription(null);
        setVisibility(GONE);
        invalidate();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private float sp(float value) {
        // The diagnostic overlay stays compact under large system font scales.
        return value * getResources().getDisplayMetrics().density;
    }
}
