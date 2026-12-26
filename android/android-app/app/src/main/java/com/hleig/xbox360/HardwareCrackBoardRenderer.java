package com.hleig.xbox360;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/** Perflab renderer for checking the original game's read-only cell state. */
final class HardwareCrackBoardRenderer {
    private static final long ACT_13_PATH = 0x75923D56665FA004L;
    private static final int TILE_PIXELS = 40;
    private static final int FRAME_PIXELS = 8;
    private static final int OPEN_TILE = 0;
    private static final int BLOCKED_TILE = 1;
    private static final int DEVICE_TILE = 2;
    private static final int[] TILE_EDGES = {0xff234e5e, 0xff305364, 0xff327985};
    private static final String[] TOOL_BUTTONS = {"A", "Y", "X"};
    private static final int[] BEAM_CORE = {0xffafffb1, 0xffffb3a3};
    private static final int[] BEAM_GLOW = {0x9934fb56, 0xaaff3a2a};
    private static final Rect[] MATERIAL_REGIONS = {
        new Rect(128, 0, 256, 128), new Rect(0, 0, 128, 128), new Rect(128, 0, 256, 128),
    };

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint hudText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint materialPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint beamPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Bitmap backdrop;
    private final Bitmap materials;
    private final RectF backdropBounds = new RectF();
    private final RectF tile = new RectF();
    private final RectF boardBounds = new RectF();
    private final RectF cursor = new RectF();
    private final Shader[] tileFinishes = {
        tileFinish(0xff102b39, 0xff091922),
        tileFinish(0xff2c4c59, 0xff172d38),
        tileFinish(0xff164c58, 0xff0a2330),
    };
    private HardwareCrackSnapshot painted;
    private Bitmap board;
    private VirtualXInputGeometry controls;

    HardwareCrackBoardRenderer(AssetManager assets) {
        backdrop = loadAsset(assets, "hleig/hwc/act13-backdrop.png", 1280, 720);
        materials = backdrop == null ? null : loadAsset(assets, "hleig/hwc/materials.png", 256, 128);
        materialPaint.setAlpha(108);
        beamPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    boolean hasOriginalSceneAssets() {
        return backdrop != null && materials != null;
    }

    boolean canDrawOriginalScene(HardwareCrackSnapshot snapshot) {
        return hasOriginalSceneAssets() && snapshot.pathHash == ACT_13_PATH
                && snapshot.width == 10 && snapshot.height == 8 && snapshot.hasBeams();
    }

    private static Bitmap loadAsset(AssetManager assets, String name, int width, int height) {
        try (InputStream stream = assets.open(name)) {
            Bitmap bitmap = BitmapFactory.decodeStream(stream);
            if (bitmap == null) return null;
            if (bitmap.getWidth() == width && bitmap.getHeight() == height) {
                bitmap.setDensity(Bitmap.DENSITY_NONE);
                return bitmap;
            }
            bitmap.recycle();
        } catch (IOException unavailable) {
            // The optional Act 13 assets only ship in the isolated test APK.
        }
        return null;
    }

    void resize(int width, int height) {
        if (backdrop != null && width > 0 && height > 0) {
            float scale = Math.min(width / (float) backdrop.getWidth(), height / (float) backdrop.getHeight());
            float halfWidth = backdrop.getWidth() * scale * 0.5f;
            float halfHeight = backdrop.getHeight() * scale * 0.5f;
            backdropBounds.set(width * 0.5f - halfWidth, height * 0.5f - halfHeight,
                    width * 0.5f + halfWidth, height * 0.5f + halfHeight);
        }
        controls = width > 0 && height > 0 ? VirtualXInputGeometry.forSurface(width, height, 0) : null;
    }

    void clear() {
        board = null;
        painted = null;
    }

    boolean draw(Canvas canvas, HardwareCrackSnapshot snapshot, int width, int height) {
        if (controls == null) {
            return false;
        }
        VirtualXInputGeometry.Button start = controls.button(VirtualXInputGeometry.BUTTON_START);
        VirtualXInputGeometry.Button upperFace = controls.button(VirtualXInputGeometry.BUTTON_Y);
        VirtualXInputGeometry.Stick rightStick = controls.rightStick();
        float pad = height * 0.025f;
        float upper = start.centerY() + start.radius() + pad;
        float lower = Math.min(rightStick.centerY()
                        - rightStick.radius() * VirtualXInputGeometry.STICK_TOUCH_RADIUS_MULTIPLIER,
                upperFace.centerY() - upperFace.radius()) - pad;
        float size = Math.min(width * 0.70f / snapshot.width, (lower - upper) / snapshot.height);
        if (size <= 0.0f) {
            return false;
        }
        float left = (width - size * snapshot.width) * 0.5f;
        float top = (upper + lower - size * snapshot.height) * 0.5f;
        float border = size * FRAME_PIXELS / TILE_PIXELS;
        boardBounds.set(left - border, top - border,
                left + snapshot.width * size + border, top + snapshot.height * size + border);
        if (board == null || painted.width != snapshot.width || painted.height != snapshot.height
                || !Arrays.equals(painted.cellTypes, snapshot.cellTypes)
                || !Arrays.equals(painted.cellOwners, snapshot.cellOwners)) {
            buildBoard(snapshot);
        }
        if (canDrawOriginalScene(snapshot)) {
            canvas.drawColor(Color.BLACK);
            canvas.drawBitmap(backdrop, null, backdropBounds, bitmapPaint);
        }
        canvas.drawBitmap(board, null, boardBounds, bitmapPaint);
        if (snapshot.hasBeams()) {
            drawBeams(canvas, snapshot, left, top, size);
        }
        if (snapshot.hasToolInventory()) {
            drawHud(canvas, snapshot, width, left, top, size);
        }

        for (int row = 0; row < snapshot.height; ++row) {
            for (int column = 0; column < snapshot.width; ++column) {
                drawDevice(canvas, snapshot, row * snapshot.width + column,
                        left + (column + 0.5f) * size, top + (row + 0.5f) * size, size);
            }
        }
        if (snapshot.cursorColumn >= 0) {
            float x = left + snapshot.cursorColumn * size;
            float y = top + snapshot.cursorRow * size;
            float inset = size * 0.08f;
            cursor.set(x + inset, y + inset, x + size - inset, y + size - inset);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(size * 0.051f);
            paint.setColor(0xffd7fcff);
            canvas.drawRoundRect(cursor, size * 0.11f, size * 0.11f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        return true;
    }

    private void drawBeams(Canvas canvas, HardwareCrackSnapshot snapshot, float left, float top, float size) {
        canvas.save();
        canvas.clipRect(left, top, left + snapshot.width * size, top + snapshot.height * size);
        for (int color = 0; color < HardwareCrackSnapshot.BEAM_COUNT; ++color) {
            int legs = snapshot.beamLegCount(color);
            for (int leg = 0; leg < legs; ++leg) {
                float x0 = left + (snapshot.beamCoordinate(color, leg, 0) + 0.5f) * size;
                float y0 = top + (snapshot.beamCoordinate(color, leg, 1) + 0.5f) * size;
                float x1 = left + (snapshot.beamCoordinate(color, leg, 2) + 0.5f) * size;
                float y1 = top + (snapshot.beamCoordinate(color, leg, 3) + 0.5f) * size;
                beamPaint.setColor(BEAM_GLOW[color]);
                beamPaint.setStrokeWidth(size * 0.155f);
                canvas.drawLine(x0, y0, x1, y1, beamPaint);
                beamPaint.setColor(BEAM_CORE[color]);
                beamPaint.setStrokeWidth(Math.max(1.0f, size * 0.048f));
                canvas.drawLine(x0, y0, x1, y1, beamPaint);
                float dx = x1 - x0;
                float dy = y1 - y0;
                float length = (float) Math.hypot(dx, dy);
                if (length >= size * 0.68f) {
                    float along = Math.min(0.56f, size / length);
                    float tipX = x0 + dx * along;
                    float tipY = y0 + dy * along;
                    float shaft = size * 0.15f / length;
                    float wing = size * 0.12f / length;
                    float tailX = tipX - dx * shaft;
                    float tailY = tipY - dy * shaft;
                    canvas.drawLine(tailX - dy * wing, tailY + dx * wing, tipX, tipY, beamPaint);
                    canvas.drawLine(tailX + dy * wing, tailY - dx * wing, tipX, tipY, beamPaint);
                }
            }
            float x = left + (snapshot.beamCoordinate(color, 0, 0) + 0.5f) * size;
            float y = top + (snapshot.beamCoordinate(color, 0, 1) + 0.5f) * size;
            beamPaint.setColor(BEAM_GLOW[color]);
            canvas.drawCircle(x, y, size * 0.26f, beamPaint);
            beamPaint.setColor(BEAM_CORE[color]);
            canvas.drawCircle(x, y, size * 0.11f, beamPaint);
        }
        canvas.restore();
    }

    private void drawHud(Canvas canvas, HardwareCrackSnapshot snapshot, int width,
            float boardLeft, float top, float size) {
        float margin = width * 0.035f;
        float end = boardLeft - size * 0.46f;
        float start = Math.max(margin, end - size * 1.62f);
        if (end - start < size) return;

        float gap = size * 0.13f;
        float height = size * 0.63f;
        float radius = size * 0.12f;
        paint.setStyle(Paint.Style.FILL);
        hudText.setTextSize(size * 0.32f);
        for (int tool = 0; tool < TOOL_BUTTONS.length; ++tool) {
            float y = top + tool * (height + gap);
            int available = snapshot.availableToolCount(tool);
            boolean ready = available > 0 && !snapshot.toolLocked(tool);
            paint.setColor(ready ? 0xff174d5d : 0xff16313e);
            canvas.drawRoundRect(start, y, end, y + height, radius, radius, paint);
            hudText.setColor(ready ? 0xffe2fcff : 0xffa8bdc8);
            hudText.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(TOOL_BUTTONS[tool], start + radius, y + height * 0.73f, hudText);
            hudText.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(Integer.toString(available), end - radius, y + height * 0.73f, hudText);
        }
        float y = top + TOOL_BUTTONS.length * (height + gap) + gap;
        paint.setColor(0xff163d39);
        canvas.drawRoundRect(start, y, end, y + height, radius, radius, paint);
        float left = start + radius;
        float middle = y + height * 0.51f;
        float bolt = size * 0.12f;
        paint.setColor(0xff86ebaf);
        paint.setStrokeWidth(Math.max(1.0f, size * 0.042f));
        canvas.drawLine(left + bolt, middle - bolt, left, middle, paint);
        canvas.drawLine(left, middle, left + bolt * 1.42f, middle, paint);
        canvas.drawLine(left + bolt * 1.42f, middle, left + bolt * 0.50f, middle + bolt, paint);
        hudText.setColor(0xffcefbe0);
        canvas.drawText(Integer.toString((int) Math.ceil(snapshot.sceneTimer)),
                end - radius, y + height * 0.73f, hudText);
    }

    private void buildBoard(HardwareCrackSnapshot snapshot) {
        int width = snapshot.width * TILE_PIXELS + FRAME_PIXELS * 2;
        int height = snapshot.height * TILE_PIXELS + FRAME_PIXELS * 2;
        Bitmap next = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        next.setDensity(Bitmap.DENSITY_NONE);
        Canvas atlas = new Canvas(next);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff357989);
        atlas.drawRoundRect(0.5f, 0.5f, width - 0.5f, height - 0.5f, 10, 10, paint);
        paint.setColor(0xff0c202b);
        atlas.drawRoundRect(2, 2, width - 2, height - 2, 8, 8, paint);
        atlas.save();
        atlas.translate(FRAME_PIXELS, FRAME_PIXELS);
        for (int row = 0; row < snapshot.height; ++row) {
            for (int column = 0; column < snapshot.width; ++column) {
                int index = row * snapshot.width + column;
                atlas.save();
                atlas.translate(column * TILE_PIXELS, row * TILE_PIXELS);
                int type = snapshot.cellTypes[index];
                drawTile(atlas, type == 0 ? OPEN_TILE : type == 3 ? BLOCKED_TILE : DEVICE_TILE,
                        snapshot.cellOwners[index]);
                atlas.restore();
            }
        }
        atlas.restore();
        board = next;
        painted = snapshot;
    }

    private void drawTile(Canvas canvas, int finish, int owner) {
        tile.set(1, 1, TILE_PIXELS - 1, TILE_PIXELS - 1);
        paint.setColor(Color.WHITE);
        paint.setShader(tileFinishes[finish]);
        canvas.drawRoundRect(tile, 3, 3, paint);
        paint.setShader(null);
        if (materials != null) {
            canvas.drawBitmap(materials, MATERIAL_REGIONS[finish], tile, materialPaint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        paint.setColor(TILE_EDGES[finish]);
        canvas.drawRoundRect(tile, 3, 3, paint);
        paint.setStyle(Paint.Style.FILL);
        if (finish == BLOCKED_TILE) {
            paint.setColor(0x295fbac6);
            canvas.drawRect(7, 10, 33, 11, paint);
            canvas.drawRect(7, 19, 33, 20, paint);
            canvas.drawRect(7, 28, 33, 29, paint);
        }
        if (owner == 0 || owner == 1) {
            paint.setColor(owner == 0 ? 0xffff917f : 0xffffd186);
            canvas.drawRect(4, TILE_PIXELS - 6, 11, TILE_PIXELS - 4, paint);
        }
    }

    private void drawDevice(Canvas canvas, HardwareCrackSnapshot snapshot, int index,
            float x, float y, float size) {
        float angle = snapshot.mirrorAngleRadians(index);
        if (Float.isFinite(angle)) {
            canvas.save();
            canvas.rotate((float) (Math.toDegrees(angle) % 360.0), x, y);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(0xff0a1e29);
            paint.setStrokeWidth(size * 0.20f);
            canvas.drawLine(x - size * 0.30f, y, x + size * 0.30f, y, paint);
            paint.setColor(0xff9df0ff);
            paint.setStrokeWidth(size * 0.10f);
            canvas.drawLine(x - size * 0.29f, y, x + size * 0.29f, y, paint);
            canvas.restore();
        } else if (snapshot.hasReceiverState(index)) {
            boolean active = snapshot.isActiveReceiver(index);
            paint.setColor(active ? 0x5275f6a5 : 0xff102b39);
            canvas.drawCircle(x, y, size * 0.34f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(size * 0.035f);
            paint.setColor(active ? 0xff80ffc2 : 0xff649eae);
            canvas.drawCircle(x, y, size * 0.24f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(active ? 0xffc9ffdf : 0xff356477);
            canvas.drawCircle(x, y, size * 0.10f, paint);
        }
    }

    private static Shader tileFinish(int light, int dark) {
        return new LinearGradient(0, 0, 0, TILE_PIXELS, light, dark, Shader.TileMode.CLAMP);
    }
}
