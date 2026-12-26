package com.hleig.xbox360;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.KeyEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/** The two Android clients use the same campaign layout as the Windows assistant. */
final class CampaignCanvas extends View {
    private static final String ASSETS = "campaign-navigation/";
    private static final int SURFACE = 0xff08161c;
    private static final int INK = 0xffe8eff6;
    private static final int MUTED = 0xffa6bed0;
    private static final int SELECTED = 0xff7ae4d3;

    private static class Chapter {
        String id;
        RectF bounds;
        RectF detailBounds;
    }

    private static class Checkpoint {
        String id;
        Chapter chapter;
        RectF bounds;
        RectF detailBounds;
        List<String> next = new ArrayList<>();
        List<Card> cards = new ArrayList<>();
    }

    private final boolean requireHistory;

    private final class Card {
        Checkpoint node;
        String kind;
        String title;
        int number;
        RectF bounds;
        RectF detailBounds;
        Bitmap preview;
        boolean available;

        void reload() {
            available = !requireHistory || CampaignCheckpoint.storySeen(getContext(), title);
            if (!available) {
                preview = null;
            } else if (isFilm() && preview == null) {
                try (InputStream input = getContext().getAssets()
                        .open(ASSETS + "previews/" + title + ".jpg")) {
                    preview = BitmapFactory.decodeStream(input);
                } catch (IOException missingPreview) {
                    // A watched event remains accessible without a preview thumbnail.
                }
            }
        }

        boolean isFilm() { return "film".equals(kind); }

        String index() { return number < 10 ? "0" + number : Integer.toString(number); }

        String caption() {
            String label = node.id + "   /   " + nameOf(kind) + (number > 0 ? " " + index() : "");
            return available ? label : label + " · " + getContext().getString(R.string.port_story_locked);
        }
    }

    private final Button[] navButtons = new Button[5];
    private final Map<String, Button> branchButtons = new LinkedHashMap<>();
    private final String[] lastBranch = {"", "1", "2A", "3A", "4"};
    private LinearLayout branchBar;
    private TextView help;

    private final Map<String, Chapter> chapters = new LinkedHashMap<>();
    private final Map<String, Checkpoint> nodes = new LinkedHashMap<>();
    private final Map<String, Bitmap> puzzleIcons = new LinkedHashMap<>();
    private final List<Card> cards = new ArrayList<>();
    private final RectF world = new RectF();
    private final RectF fitBounds = new RectF();
    private final RectF visible = new RectF();
    private final RectF box = new RectF();
    private final Path line = new Path();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final ScaleGestureDetector scaleGesture;
    private final float density;
    private final int touchSlop;
    private float zoom = 1;
    private float offsetX;
    private float offsetY;
    private float startX;
    private float startY;
    private float lastX;
    private float lastY;
    private float pinchX;
    private float pinchY;
    private boolean moved;
    private Chapter detail;
    private Card selected;
    private Consumer<Card> onSelection;
    private TextView zoomLabel;

    static Dialog create(Activity activity, BiConsumer<CampaignCheckpoint.Target, Dialog> jump) {
        return create(activity, jump, false);
    }

    static Dialog create(Activity activity, BiConsumer<CampaignCheckpoint.Target, Dialog> jump,
            boolean requireHistory) {
        CampaignCanvas canvas;
        try {
            canvas = requireHistory ? new CampaignCanvas(activity, true) : new CampaignCanvas(activity);
        } catch (IOException | JSONException error) {
            Toast.makeText(activity, activity.getString(R.string.port_tree_error), Toast.LENGTH_LONG).show();
            return null;
        }
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(canvas.dp(10), canvas.dp(3), canvas.dp(10), canvas.dp(3));
        root.setBackground(surface(0xff0b1e26, canvas.dp(10)));
        boolean compact = activity.getResources().getConfiguration().screenWidthDp < 665;
        LinearLayout bar = new LinearLayout(activity);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        HorizontalScrollView routeScroll = new HorizontalScrollView(activity);
        routeScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout routes = new LinearLayout(activity);
        String[] chapterLabels = {activity.getString(R.string.port_overview), activity.getString(R.string.port_chapter_one),
                activity.getString(R.string.port_chapter_two), activity.getString(R.string.port_chapter_three), activity.getString(R.string.port_chapter_four)};
        for (int i = 0; i < chapterLabels.length; i++) {
            final int number = i;
            String caption = chapterLabels[i];
            if (compact && i > 0) caption = activity.getString(R.string.port_chapter_short, i);
            Button tab = addButton(activity, routes, caption, compact ? (i == 0 ? 68 : 56) : 82,
                    () -> { if (number == 0) canvas.fitAll(); else canvas.showChapterGroup(number); });
            tab.setContentDescription(chapterLabels[i]);
            canvas.navButtons[i] = tab;
        }
        routeScroll.addView(routes);
        bar.addView(routeScroll, new LinearLayout.LayoutParams(0, -2, 1));
        if (!compact) {
            canvas.zoomLabel = new TextView(activity);
            canvas.zoomLabel.setTextColor(MUTED);
            canvas.zoomLabel.setTextSize(12);
            canvas.zoomLabel.setGravity(Gravity.CENTER);
            bar.addView(canvas.zoomLabel, new LinearLayout.LayoutParams(canvas.dp(52), canvas.dp(48)));
        }
        addButton(activity, bar, "−", 48, () -> canvas.zoomBy(.8f)).setContentDescription(activity.getString(R.string.port_zoom_out));
        addButton(activity, bar, "+", 48, () -> canvas.zoomBy(1.25f)).setContentDescription(activity.getString(R.string.port_zoom_in));
        addButton(activity, bar, "×", 48, dialog::dismiss).setContentDescription(activity.getString(R.string.port_close));
        root.addView(bar, new LinearLayout.LayoutParams(-1, canvas.dp(54)));

        root.addView(canvas, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout footer = new LinearLayout(activity);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        canvas.branchBar = new LinearLayout(activity);
        for (Chapter chapter : canvas.chapters.values()) {
            if (chapter.id.length() <= 1) continue;
            Button branch = addButton(activity, canvas.branchBar, chapter.id, 50, () -> canvas.showChapter(chapter));
            branch.setContentDescription(activity.getString(R.string.port_route, chapter.id));
            canvas.branchButtons.put(chapter.id, branch);
        }
        footer.addView(canvas.branchBar, new LinearLayout.LayoutParams(-2, -2));
        TextView selection = new TextView(activity);
        canvas.help = selection;
        selection.setTextColor(MUTED);
        selection.setTextSize(13);
        selection.setPaddingRelative(canvas.dp(8), 0, canvas.dp(8), 0);
        selection.setMaxLines(2);
        selection.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        footer.addView(selection, new LinearLayout.LayoutParams(0, -2, 1));
        Button cancel = addButton(activity, footer, activity.getString(R.string.port_cancel), 69, () -> canvas.select(null));
        cancel.setVisibility(GONE);
        Button go = addButton(activity, footer, activity.getString(R.string.port_confirm_jump), 112, () -> {
            if (canvas.selected == null) return;
            Card card = canvas.selected;
            String node = card.node.id;
            CampaignCheckpoint.Target target = new CampaignCheckpoint.Target(node, card.title);
            if (requireHistory && !CampaignCheckpoint.canReplay(activity, target)) {
                card.available = false;
                card.preview = null;
                canvas.onSelection.accept(card);
                canvas.invalidate();
                return;
            }
            android.util.Log.i("HLEIG-STORY", "confirmed checkpoint=" + node
                    + " elapsed_ms=" + target.startedAt);
            canvas.select(null);
            View loading = CampaignAssistant.jumpLoading(activity, node);
            root.removeAllViews();
            root.setPadding(0, 0, 0, 0);
            root.addView(loading, new LinearLayout.LayoutParams(-1, -1));
            Window transition = dialog.getWindow();
            if (transition != null) {
                transition.setWindowAnimations(0);
                transition.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                transition.setDimAmount(0);
            }
            dialog.setCancelable(false);
            if (android.os.Build.VERSION.SDK_INT >= 29 && root.isHardwareAccelerated()) {
                root.getViewTreeObserver().registerFrameCommitCallback(() ->
                        android.util.Log.i("HLEIG-STORY", "loading_drawn elapsed_ms="
                                + android.os.SystemClock.elapsedRealtime()));
            }
            loading.postOnAnimation(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) jump.accept(target, dialog);
            });
        });
        active(go, true);
        go.setVisibility(GONE);
        canvas.onSelection = card -> {
            cancel.setVisibility(card == null ? GONE : VISIBLE);
            boolean unlocked = card != null && card.available;
            go.setEnabled(unlocked);
            go.setVisibility(unlocked ? VISIBLE : GONE);
            canvas.refreshNav();
        };
        root.addView(footer, new LinearLayout.LayoutParams(-1, canvas.dp(54)));
        canvas.refreshNav();

        dialog.setContentView(root);
        dialog.setOnKeyListener((owner, key, event) -> {
            if (!event.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD)
                    && !event.isFromSource(android.view.InputDevice.SOURCE_DPAD)) return false;
            boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
            switch (key) {
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (down) canvas.selectAdjacent(key == KeyEvent.KEYCODE_DPAD_UP
                            || key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                    return true;
                case KeyEvent.KEYCODE_BUTTON_A:
                    if (down && event.getRepeatCount() == 0 && go.isEnabled() && go.isShown()) {
                        go.performClick();
                    }
                    return true;
                case KeyEvent.KEYCODE_BUTTON_B:
                    if (down && event.getRepeatCount() == 0) {
                        if (canvas.selected != null) canvas.select(null);
                        else owner.dismiss();
                    }
                    return true;
                case KeyEvent.KEYCODE_BUTTON_L1:
                case KeyEvent.KEYCODE_BUTTON_R1:
                    if (down) canvas.zoomBy(key == KeyEvent.KEYCODE_BUTTON_L1 ? .8f : 1.25f);
                    return true;
                default:
                    return false;
            }
        });
        dialog.setOnShowListener(ignored -> {
            if (!requireHistory) return;
            for (Card card : canvas.cards) card.reload();
            canvas.onSelection.accept(canvas.selected);
            canvas.invalidate();
            canvas.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        });
        dialog.setOnDismissListener(ignored -> canvas.select(null));
        return dialog;
    }

    static void show(Activity activity, Dialog dialog) {
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            View host = activity.getWindow().getDecorView();
            window.setBackgroundDrawable(new ColorDrawable(0));
            int w = activity.findViewById(android.R.id.content).getWidth();
            if (w <= 0) w = host.getWidth();
            window.setLayout((int) (w * .96f), (int) (host.getHeight() * .95f));
            window.setDimAmount(.46f);
            window.getDecorView().setSystemUiVisibility(host.getSystemUiVisibility());
        }
    }

    private CampaignCanvas(Context context) throws IOException, JSONException {
        this(context, false);
    }

    private CampaignCanvas(Context context, boolean requireHistory) throws IOException, JSONException {
        super(context);
        this.requireHistory = requireHistory;
        density = context.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setFocusable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentDescription(getContext().getString(R.string.port_tree_canvas));
        load();
        fitBounds.set(world);
        scaleGesture = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector detector) {
                moved = true;
                pinchX = detector.getFocusX();
                pinchY = detector.getFocusY();
                return true;
            }

            @Override public boolean onScale(ScaleGestureDetector detector) {
                float x = detector.getFocusX(), y = detector.getFocusY();
                pan(x - pinchX, y - pinchY, false);
                zoomAt(x, y, detector.getScaleFactor());
                pinchX = x;
                pinchY = y;
                return true;
            }
        });
        scaleGesture.setQuickScaleEnabled(false);
    }

    private void load() throws IOException, JSONException {
        for (String kind : new String[]{"chase", "virus", "hardware"}) {
            try (InputStream input = getContext().getAssets().open(ASSETS + "icons/" + kind + ".png")) {
                puzzleIcons.put(kind, BitmapFactory.decodeStream(input));
            } catch (IOException missingIcon) {
                // A development build without extracted assets can still browse the tree.
            }
        }
        JSONObject document;
        try (InputStream input = getContext().getAssets().open(ASSETS + "campaign-canvas.json");
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] block = new byte[4096];
            int length;
            while ((length = input.read(block)) != -1) out.write(block, 0, length);
            document = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        }
        world.set(0, 0, document.getInt("width"), document.getInt("height"));
        JSONObject cardSize = document.getJSONObject("card");
        int cardWidth = cardSize.getInt("width"), cardHeight = cardSize.getInt("height");
        int step = cardWidth + cardSize.getInt("gap");
        JSONArray groups = document.getJSONArray("chapters");
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.getJSONObject(i);
            Chapter chapter = new Chapter();
            chapter.id = group.getString("id");
            chapter.bounds = bounds(group);
            chapters.put(chapter.id, chapter);
            chapter.detailBounds = new RectF();
            JSONArray entries = group.getJSONArray("nodes");
            for (int j = 0; j < entries.length(); j++) {
                JSONObject entry = entries.getJSONObject(j);
                Checkpoint node = new Checkpoint();
                node.id = entry.getString("id");
                node.chapter = chapter;
                node.bounds = bounds(entry);
                node.detailBounds = new RectF();
                nodes.put(node.id, node);
                JSONArray next = entry.getJSONArray("next");
                for (int k = 0; k < next.length(); k++) node.next.add(next.getString(k));
                JSONArray content = entry.getJSONArray("cards");
                for (int k = 0; k < content.length(); k++) {
                    JSONObject item = content.getJSONObject(k);
                    Card card = new Card();
                    card.node = node;
                    card.kind = item.getString("kind");
                    card.title = item.getString("label");
                    card.number = item.optInt("number");
                    float left = node.bounds.left + 9 + k * step, top = node.bounds.top + 30;
                    card.bounds = new RectF(left, top, left + cardWidth, top + cardHeight);
                    card.detailBounds = new RectF();
                    card.reload();
                    node.cards.add(card);
                    cards.add(card);
                }
            }
        }
    }

    private static RectF bounds(JSONObject object) throws JSONException {
        int x = object.getInt("x"), y = object.getInt("y");
        return new RectF(x, y, x + object.getInt("w"), y + object.getInt("h"));
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        if (detail != null) layoutChapter(detail);
        else if (!fitBounds.isEmpty()) fit(fitBounds, false);
        revealSelection();
    }

    // Both accessibility navigation and a resized dialog can put the selected
    // card outside the viewport. Preserve the user's zoom when bringing it back.
    private void revealSelection() {
        if (selected == null || cardBounds(selected) == null || getWidth() < 1 || getHeight() < 1) return;
        Rect r = screenBounds(selected);
        if (r.left < 0 || r.top < 0 || r.right > getWidth() || r.bottom > getHeight()) {
            pan(getWidth() * .5f - r.exactCenterX(), getHeight() * .5f - r.exactCenterY(), true);
            sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        }
    }

    private void fitAll() {
        detail = null;
        select(null);
        fit(world, false);
        refreshNav();
    }

    private void showChapterGroup(int number) {
        if (number < 1 || number > 4) return;
        Chapter chapter = chapters.get(lastBranch[number]);
        if (chapter != null) showChapter(chapter);
    }

    private void showChapter(Chapter chapter) {
        lastBranch[chapter.id.charAt(0) - '0'] = chapter.id;
        detail = chapter;
        select(null);
        layoutChapter(chapter);
        refreshNav();
    }

    private void refreshNav() {
        if (help == null) return;
        int chapter = detail == null ? 0 : detail.id.charAt(0) - '0';
        for (int i = 0; i < navButtons.length; i++) active(navButtons[i], chapter == i);
        for (Map.Entry<String, Button> entry : branchButtons.entrySet()) {
            String id = entry.getKey();
            entry.getValue().setVisibility(id.charAt(0) - '0' == chapter ? VISIBLE : GONE);
            active(entry.getValue(), detail != null && detail.id.equals(id));
        }
        branchBar.setVisibility(selected == null && (chapter == 2 || chapter == 3) ? VISIBLE : GONE);
        if (selected != null) {
            help.setText(selected.available
                    ? getContext().getString(R.string.port_jump_to, selected.caption())
                    : getContext().getString(R.string.port_seen_required));
        } else if (detail == null) {
            help.setText(getContext().getString(R.string.port_tree_hint));
        } else {
            help.setText(getContext().getString(R.string.port_detail_hint));
        }
    }

    // Keep all cards belonging to the same checkpoint together. Wrap checkpoints
    // to the next line before a branch would turn into a row of unreadable icons.
    private void layoutChapter(Chapter chapter) {
        if (getWidth() < 1 || getHeight() < 1) return;
        float defaultZoom = defaultZoom();
        float available = getWidth() / defaultZoom - 24;
        float x = 12, y = 10, right = 0;
        for (Checkpoint node : nodes.values()) {
            if (node.chapter != chapter) continue;
            if (x > 12 && x + node.bounds.width() > available + 12) {
                x = 12;
                y += 166;
            }
            node.detailBounds.set(node.bounds);
            node.detailBounds.offsetTo(x, y);
            for (Card card : node.cards) {
                card.detailBounds.set(card.bounds);
                card.detailBounds.offset(x - node.bounds.left, y - node.bounds.top);
            }
            right = Math.max(right, node.detailBounds.right);
            x = node.detailBounds.right + 18;
        }
        chapter.detailBounds.set(0, 0, right + 12, y + 160);
        fit(chapter.detailBounds, true);
    }

    private float defaultZoom() {
        float limit = Math.min(getWidth() / 508f, getHeight() / 170f);
        return Math.max(.78f * density, Math.min(.98f * density, limit));
    }

    private RectF nodeBounds(Checkpoint node) {
        return detail == null ? node.bounds : detail == node.chapter ? node.detailBounds : null;
    }

    private RectF cardBounds(Card card) {
        return detail == null ? card.bounds : detail == card.node.chapter ? card.detailBounds : null;
    }

    private float fitScale(RectF rect) {
        return Math.max(.025f, Math.min((getWidth() - dp(44)) / rect.width(),
                (getHeight() - dp(42)) / rect.height()));
    }

    private void fit(RectF rect, boolean readable) {
        fitBounds.set(rect);
        if (getWidth() < 1 || getHeight() < 1) return;
        zoom = readable ? defaultZoom() : Math.min(1.35f * density, fitScale(rect));
        offsetX = Math.max(0, (getWidth() - rect.width() * zoom) / 2) - rect.left * zoom;
        offsetY = Math.max(0, (getHeight() - rect.height() * zoom) / 2) - rect.top * zoom;
        updateZoomLabel();
        invalidate();
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }

    private void zoomBy(float scale) { zoomAt(getWidth() / 2f, getHeight() / 2f, scale); }

    private void zoomAt(float x, float y, float factor) {
        float worldX = (x - offsetX) / zoom, worldY = (y - offsetY) / zoom;
        zoom = Math.max(detail == null ? fitScale(world) : .55f * density,
                Math.min(2.5f * density, zoom * factor));
        offsetX = x - worldX * zoom;
        offsetY = y - worldY * zoom;
        contain();
        fitBounds.setEmpty();
        updateZoomLabel();
        invalidate();
    }

    private void contain() {
        RectF bounds = detail == null ? world : detail.detailBounds;
        float dx = getWidth() - bounds.width() * zoom, dy = getHeight() - bounds.height() * zoom;
        offsetX = (dx > 0 ? dx / 2 : Math.max(dx, Math.min(0, offsetX + bounds.left * zoom)))
                - bounds.left * zoom;
        offsetY = (dy > 0 ? dy / 2 : Math.max(dy, Math.min(0, offsetY + bounds.top * zoom)))
                - bounds.top * zoom;
    }

    private void updateZoomLabel() {
        if (zoomLabel == null) return;
        String value = Math.round(zoom * 100 / density) + "%";
        if (!value.contentEquals(zoomLabel.getText())) zoomLabel.setText(value);
    }

    private void pan(float dx, float dy, boolean invalidateNow) {
        offsetX += dx;
        offsetY += dy;
        if (invalidateNow) contain();
        fitBounds.setEmpty();
        if (invalidateNow) invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        scaleGesture.onTouchEvent(event);
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startX = lastX = x;
                startY = lastY = y;
                moved = false;
                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                moved = true;
                break;
            case MotionEvent.ACTION_POINTER_UP:
                int keep = event.getActionIndex() == 0 ? 1 : 0;
                lastX = event.getX(keep);
                lastY = event.getY(keep);
                break;
            case MotionEvent.ACTION_MOVE:
                if (scaleGesture.isInProgress() || event.getPointerCount() > 1) break;
                if (!moved && Math.abs(x - startX) + Math.abs(y - startY) < touchSlop) break;
                pan(x - lastX, y - lastY, true);
                lastX = x;
                lastY = y;
                moved = true;
                break;
            case MotionEvent.ACTION_UP:
                if (!moved) {
                    touchAt(x, y);
                    performClick();
                }
                sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
                break;
            default:
                break;
        }
        return true;
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    private boolean isOverview() { return detail == null && zoom < .40f * density; }

    private void touchAt(float screenX, float screenY) {
        float x = (screenX - offsetX) / zoom, y = (screenY - offsetY) / zoom;
        for (Chapter chapter : chapters.values()) {
            if (detail != null) break;
            chapterBadge(chapter);
            if (box.contains(screenX, screenY) ||
                    (detail == null && isOverview() && chapter.bounds.contains(x, y))) {
                showChapter(chapter);
                return;
            }
        }
        for (Card card : cards) {
            RectF bounds = cardBounds(card);
            if (bounds != null && bounds.contains(x, y)) {
                select(card);
                return;
            }
        }
        select(null);
    }

    private void selectAdjacent(int direction) {
        int count = cards.size();
        if (count == 0) return;
        int index = selected == null ? (direction > 0 ? -1 : 0) : cards.indexOf(selected);
        for (int n = 0; n < count; n++) {
            index = (index + direction + count) % count;
            Card card = cards.get(index);
            if (cardBounds(card) == null) continue;
            select(card);
            revealSelection();
            return;
        }
    }

    private void select(Card card) {
        if (card != null && requireHistory) card.reload();
        if (selected == card && (card == null || !requireHistory)) return;
        selected = card;
        if (onSelection != null) onSelection.accept(card);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(SURFACE);
        drawGrid(canvas);
        if (isOverview()) {
            drawMap(canvas);
            return;
        }
        float x = -offsetX / zoom, y = -offsetY / zoom;
        visible.set(x, y, x + getWidth() / zoom, y + getHeight() / zoom);
        canvas.save();
        canvas.translate(offsetX, offsetY);
        canvas.scale(zoom, zoom);
        for (Chapter chapter : chapters.values()) {
            if (detail != null) break;
            RectF bounds = chapter.bounds;
            if (RectF.intersects(bounds, visible))
                shape(canvas, bounds, 17, 0xff19283b, 0xff2e4255, 1.6f);
        }
        drawLinks(canvas);
        for (Checkpoint node : nodes.values()) {
            RectF bounds = nodeBounds(node);
            if (bounds == null || !RectF.intersects(bounds, visible)) continue;
            shape(canvas, bounds, 10, 0xff102a34, 0xff294953, 1.3f);
            if (!isOverview())
                text(canvas, node.id, bounds.left + 10, bounds.top + 16, 15, MUTED, true);
            for (Card card : node.cards) drawCard(canvas, card);
        }
        canvas.restore();
        for (Chapter chapter : chapters.values()) {
            if (detail != null || !RectF.intersects(chapter.bounds, visible)) continue;
            chapterBadge(chapter);
            shape(canvas, box, dp(5), 0xff243e52, 0, 0);
            text(canvas, chapterTitle(chapter), box.left + dp(6), box.centerY(), dp(12), INK, true);
        }
    }

    private String chapterTitle(Chapter chapter) {
        if (chapter.id.length() > 1) return getContext().getString(R.string.port_route, chapter.id);
        return navButtons[chapter.id.charAt(0) - '0'].getContentDescription().toString();
    }

    private void chapterBadge(Chapter chapter) {
        RectF r = chapter.bounds;
        if (isOverview()) {
            float cx = offsetX + r.centerX() * zoom, cy = offsetY + r.centerY() * zoom;
            float halfWidth = Math.min(dp(71), 572 * zoom);
            float halfHeight = Math.min(dp(23), 148 * zoom);
            box.set(cx - halfWidth, cy - halfHeight, cx + halfWidth, cy + halfHeight);
        } else {
            float left = offsetX + r.left * zoom + dp(4);
            float top = offsetY + r.top * zoom + dp(3);
            box.set(left, top, left + dp(94), top + dp(21));
        }
    }

    private void drawMap(Canvas canvas) {
        // Derive the branch connections from the same events used for play.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2));
        paint.setColor(0xff448b8a);
        for (Checkpoint node : nodes.values()) {
            for (String id : node.next) {
                Checkpoint next = nodes.get(id);
                if (next == null || node.chapter == next.chapter) continue;
                chapterBadge(node.chapter);
                float from = box.right, y = box.centerY();
                chapterBadge(next.chapter);
                float to = box.left, y2 = box.centerY(), middle = (from + to) / 2;
                line.rewind();
                line.moveTo(from, y);
                line.cubicTo(middle, y, middle, y2, to, y2);
                canvas.drawPath(line, paint);
            }
        }
        for (Chapter chapter : chapters.values()) {
            chapterBadge(chapter);
            boolean split = chapter.id.length() > 1;
            shape(canvas, box, dp(5), split ? 0xff123039 : 0xff144447,
                    split ? 0xff36606b : 0xff65c6b9, dp(1));
            String title = box.width() > dp(91) ? chapterTitle(chapter) : chapter.id;
            paint.setTextAlign(Paint.Align.CENTER);
            text(canvas, title, box.centerX(), box.centerY(),
                    Math.min(dp(15), Math.max(dp(10), box.height() * .45f)), INK, true);
            paint.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawGrid(Canvas canvas) {
        float pitch = Math.max(dp(18), 96 * zoom);
        paint.setColor(0xff182e35);
        paint.setStyle(Paint.Style.FILL);
        for (float y = (offsetY % pitch + pitch) % pitch; y < getHeight(); y += pitch) {
            for (float x = (offsetX % pitch + pitch) % pitch; x < getWidth(); x += pitch)
                canvas.drawCircle(x, y, dp(1), paint);
        }
    }

    private void drawLinks(Canvas canvas) {
        paint.setStyle(Paint.Style.STROKE);
        for (Checkpoint node : nodes.values()) {
            RectF bounds = nodeBounds(node);
            if (bounds == null) continue;
            float x = bounds.right, y = bounds.top + 71;
            for (String id : node.next) {
                RectF target = nodeBounds(nodes.get(id));
                if (target == null ||
                        (detail != null && (target.top != bounds.top || target.left <= x))) continue;
                float end = target.left, endY = target.top + 71, mid = (x + end) / 2;
                boolean branch = y != endY;
                paint.setColor(branch ? 0xff59b4b1 : 0xff4e7389);
                paint.setStrokeWidth(Math.max(branch ? 3 : 2, density / zoom));
                line.rewind();
                line.moveTo(x, y);
                line.cubicTo(mid, y, mid, endY, end, endY);
                canvas.drawPath(line, paint);
            }
        }
    }

    private void drawCard(Canvas canvas, Card card) {
        RectF r = cardBounds(card);
        boolean film = card.isFilm();
        boolean choice = "choice".equals(card.kind);
        int accent = card.kind.equals("hardware") ? 0xfff2b679 :
                card.kind.equals("chase") ? 0xff6ec0f4 : 0xff82d4bc;
        shape(canvas, r, 7, 0xff0c1c25, card == selected ? SELECTED : 0xff30545e,
                card == selected ? 3 : 1.4f);
        if (!card.available) {
            // The route stays navigable without disclosing an unwatched frame.
            float x = r.centerX(), y = r.top + 26;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.5f);
            box.set(x - 7, y - 12, x + 7, y + 7);
            paint.setColor(MUTED);
            canvas.drawArc(box, 180, 180, false, paint);
            box.set(x - 12, y - 3, x + 12, y + 14);
            shape(canvas, box, 3, 0xff254151, MUTED, 1.8f);
            text(canvas, nameOf(card.kind), r.left + 10, r.top + 65, 14, MUTED, true);
            if (card.number > 0) text(canvas, card.index(), r.left + 9, r.top + 17, 13, MUTED, true);
            text(canvas, getContext().getString(R.string.port_story_locked),
                    r.left + 10, r.bottom - 14, 13, MUTED, false);
            return;
        }
        if (film && card.preview != null) {
            box.set(r.left + 3, r.top + 3, r.right - 3, r.top + 84);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xffffffff);
            canvas.drawBitmap(card.preview, null, box, paint);
        } else if (film) {
            text(canvas, nameOf("film"), r.left + 12, r.top + 51, 15, MUTED, true);
        } else if (choice) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.5f);
            paint.setColor(0xffeab17b);
            float x = r.centerX(), y = r.top + 35;
            line.rewind();
            line.moveTo(x - 25, y);
            line.lineTo(x - 5, y);
            line.lineTo(x + 10, y - 15);
            line.lineTo(x + 25, y - 15);
            line.moveTo(x - 5, y);
            line.lineTo(x + 10, y + 15);
            line.lineTo(x + 25, y + 15);
            canvas.drawPath(line, paint);
            text(canvas, nameOf("choice"), r.left + 10, r.top + 68, 15, 0xffedc090, true);
        } else if (card.number > 0) {
            box.set(r.left + 10, r.top + 8, r.left + 68, r.top + 55);
            shape(canvas, box, 6, 0xff0f1c2c, 0xff294953, 1.4f);
            Bitmap icon = puzzleIcons.get(card.kind);
            if (icon != null) {
                float scale = Math.min(50f / icon.getWidth(), 42f / icon.getHeight());
                float x = box.centerX(), y = box.centerY();
                float w = icon.getWidth() * scale / 2, h = icon.getHeight() * scale / 2;
                box.set(x - w, y - h, x + w, y + h);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xffffffff);
                canvas.drawBitmap(icon, null, box, paint);
            }
            text(canvas, nameOf(card.kind), r.left + 10, r.top + 68, 15, INK, true);
        }
        if (card.number > 0) {
            if (film) box.set(r.left + 8, r.top + 8, r.left + 41, r.top + 31);
            else box.set(r.right - 50, r.top + 11, r.right - 12, r.top + 45);
            shape(canvas, box, 5, 0xeb0f1a28, 0, 0);
            text(canvas, card.index(), box.left + (film ? 7 : 10), box.centerY(), 15,
                    film ? INK : accent, true);
        }
        String caption = film ? nameOf("film") :
                choice ? getContext().getString(R.string.port_choose_route) : getContext().getString(R.string.port_minigame);
        text(canvas, caption, r.left + 9, r.bottom - 13, 13, film ? INK : MUTED, false);
    }

    private void shape(Canvas canvas, RectF rect, float radius, int fill, int border, float stroke) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        canvas.drawRoundRect(rect, radius, radius, paint);
        if (stroke > 0) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(border);
            canvas.drawRoundRect(rect, radius, radius, paint);
        }
    }

    private void text(Canvas canvas, String value, float x, float mid, float size, int color, boolean bold) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        paint.setTextSize(size);
        canvas.drawText(value, x, mid - (paint.ascent() + paint.descent()) / 2, paint);
    }

    private String nameOf(String kind) {
        switch (kind) {
            case "chase": return getContext().getString(R.string.port_trace);
            case "virus": return getContext().getString(R.string.port_virus);
            case "hardware": return getContext().getString(R.string.port_hardware);
            case "film": return getContext().getString(R.string.port_film);
            case "choice": return getContext().getString(R.string.port_choice);
            default: return getContext().getString(R.string.port_checkpoint);
        }
    }

    @Override public AccessibilityNodeProvider getAccessibilityNodeProvider() { return accessibility; }

    private final AccessibilityNodeProvider accessibility = new AccessibilityNodeProvider() {
        @Override public AccessibilityNodeInfo createAccessibilityNodeInfo(int id) {
            if (id == View.NO_ID) {
                AccessibilityNodeInfo host = AccessibilityNodeInfo.obtain(CampaignCanvas.this);
                onInitializeAccessibilityNodeInfo(host);
                if (isOverview()) {
                    for (int i = 0; i < chapters.size(); i++) {
                        chapterBadge(new ArrayList<>(chapters.values()).get(i));
                        if (box.intersects(0, 0, getWidth(), getHeight()))
                            host.addChild(CampaignCanvas.this, cards.size() + i);
                    }
                    return host;
                }
                for (int i = 0; i < cards.size(); i++) {
                    if (screenBounds(cards.get(i)).intersects(0, 0, getWidth(), getHeight()))
                        host.addChild(CampaignCanvas.this, i);
                }
                return host;
            }
            if (isOverview()) {
                int index = id - cards.size();
                if (index < 0 || index >= chapters.size()) return null;
                Chapter chapter = new ArrayList<>(chapters.values()).get(index);
                chapterBadge(chapter);
                Rect rect = new Rect();
                box.roundOut(rect);
                return makeNode(id, chapterTitle(chapter), false, rect);
            }
            if (id < 0 || id >= cards.size() || cardBounds(cards.get(id)) == null) return null;
            Card card = cards.get(id);
            return makeNode(id, card.caption(), card == selected, screenBounds(card));
        }

        private AccessibilityNodeInfo makeNode(int id, String title, boolean chosen, Rect rect) {
            AccessibilityNodeInfo info = AccessibilityNodeInfo.obtain();
            info.setSource(CampaignCanvas.this, id);
            info.setParent(CampaignCanvas.this);
            info.setClassName(Button.class.getName());
            info.setPackageName(getContext().getPackageName());
            info.setText(title);
            info.setEnabled(true);
            info.setClickable(true);
            info.setSelected(chosen);
            info.setFocusable(true);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
            info.setVisibleToUser(rect.intersect(0, 0, getWidth(), getHeight()) && isShown());
            info.setBoundsInParent(rect);
            int[] position = new int[2];
            getLocationOnScreen(position);
            rect.offset(position[0], position[1]);
            info.setBoundsInScreen(rect);
            return info;
        }

        @Override public boolean performAction(int id, int action, Bundle args) {
            if (action != AccessibilityNodeInfo.ACTION_CLICK) return false;
            if (isOverview()) {
                int index = id - cards.size();
                if (index < 0 || index >= chapters.size()) return false;
                showChapter(new ArrayList<>(chapters.values()).get(index));
                return true;
            }
            if (id < 0 || id >= cards.size()) return false;
            if (cardBounds(cards.get(id)) == null) return false;
            select(cards.get(id));
            revealSelection();
            return true;
        }
    };

    private Rect screenBounds(Card card) {
        RectF rect = cardBounds(card);
        if (rect == null) return new Rect();
        return new Rect(Math.round(rect.left * zoom + offsetX), Math.round(rect.top * zoom + offsetY),
                Math.round(rect.right * zoom + offsetX), Math.round(rect.bottom * zoom + offsetY));
    }

    private int dp(float value) { return Math.round(value * density); }

    private static GradientDrawable surface(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private static void active(Button button, boolean selected) {
        int radius = Math.round(6 * button.getResources().getDisplayMetrics().density);
        button.setSelected(selected);
        button.setTextColor(selected ? SURFACE : INK);
        button.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x485ebbb5),
                surface(selected ? SELECTED : 0xff14303b, radius), null));
    }

    private static Button addButton(Context context, LinearLayout row, String text, int width, Runnable press) {
        float density = context.getResources().getDisplayMetrics().density;
        Button button = new Button(context);
        button.setAllCaps(false);
        button.setText(text);
        button.setTextSize(13);
        button.setTextColor(INK);
        button.setPadding(0, 0, 0, 0);
        button.setMinimumHeight(0);
        button.setMinHeight(0);
        button.setSingleLine(true);
        button.setAutoSizeTextTypeUniformWithConfiguration(10, text.length() == 1 ? 22 : 14, 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
        button.setStateListAnimator(null);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        active(button, false);
        button.setOnClickListener(view -> press.run());
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(Math.round(width * density),
                Math.round(48 * density));
        size.setMarginEnd(Math.round(4 * density));
        row.addView(button, size);
        return button;
    }
}
