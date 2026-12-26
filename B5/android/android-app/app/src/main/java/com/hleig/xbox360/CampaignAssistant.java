package com.hleig.xbox360;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;


import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;

public final class CampaignAssistant {
    public static final int PLAY_REQUEST = 518;
    private static final String ENABLED = "hleig.campaign_assistant";
    private static final String NODE = "hleig.assistant_node";
    private static final String ENGINE_PID = "hleig.assistant_engine_pid";
    private static final int DOT_ID = View.generateViewId();

    private CampaignAssistant() {}

    public static CheckBox setting(Context context) {
        CheckBox checkbox = new CheckBox(context);
        checkbox.setText(context.getString(R.string.port_assistant_enabled));
        checkbox.setChecked(context.getSharedPreferences("campaign-launcher", 0)
                .getBoolean(ENABLED, false));
        checkbox.setOnCheckedChangeListener((view, checked) ->
                context.getSharedPreferences("campaign-launcher", 0).edit()
                        .putBoolean(ENABLED, checked).apply());
        return checkbox;
    }

    public static void configureLaunch(Context context, Intent game, boolean singlePlayer) {
        boolean enabled = singlePlayer && context.getSharedPreferences("campaign-launcher", 0)
                .getBoolean(ENABLED, false);
        game.putExtra(ENABLED, enabled);
    }

    public static boolean enabledForLaunch(Intent intent) {
        return intent.getBooleanExtra(ENABLED, false);
    }

    public static void configureNative(Intent intent) throws ErrnoException {
        if (enabledForLaunch(intent)) {
            Os.setenv("HLEIG_CAMPAIGN_ASSISTANT", "1", true);
        } else {
            Os.unsetenv("HLEIG_CAMPAIGN_ASSISTANT");
        }
        CampaignCheckpoint.configureEnding(intent);
    }

    public static void attach(Activity activity) {
        attach(activity, (target, loadingDialog) -> false);
    }

    public static void attach(Activity activity, BiPredicate<CampaignCheckpoint.Target, Dialog> tryWarmJump) {
        attach(activity, tryWarmJump, false);
    }

    // Opt in only on a frontend with a connected presentation-history producer.
    public static void attachWithHistory(Activity activity,
            BiPredicate<CampaignCheckpoint.Target, Dialog> tryWarmJump) {
        attach(activity, tryWarmJump, true);
    }

    private static void attach(Activity activity,
            BiPredicate<CampaignCheckpoint.Target, Dialog> tryWarmJump, boolean requireHistory) {
        if (!activity.getIntent().getBooleanExtra(ENABLED, false)
                || activity.findViewById(DOT_ID) != null) return;
        LinearLayout overlay = new LinearLayout(activity);
        overlay.setGravity(Gravity.TOP);
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(-2, -2,
                Gravity.TOP | Gravity.END);
        int top = dp(activity, 64);
        int end = dp(activity, 10);
        position.topMargin = top;
        position.setMarginEnd(end);
        activity.addContentView(overlay, position);
        View content = (View) overlay.getParent();
        int[] safeInsets = new int[2];
        Runnable place = () -> {
            // Godot lays out Pause at y=38, with the bottom of its hit box at y=59
            // in the 1280x720 viewport. Reserve that row including any letterboxing.
            float scale = Math.min(content.getWidth() / 1280f, content.getHeight() / 720f);
            float letterbox = (content.getHeight() - 720f * scale) / 2f;
            int belowPause = Math.round(letterbox + 60f * scale) + dp(activity, 6);
            int insetTop = Math.max(Math.max(top, belowPause), safeInsets[0]);
            int insetEnd = end + safeInsets[1];
            if (position.topMargin != insetTop || position.getMarginEnd() != insetEnd) {
                position.topMargin = insetTop;
                position.setMarginEnd(insetEnd);
                overlay.setLayoutParams(position);
            }
        };
        content.addOnLayoutChangeListener((view, left, y, right, bottom,
                oldLeft, oldY, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft || bottom - y != oldBottom - oldY) place.run();
        });
        overlay.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null) {
                safeInsets[0] = insets.getDisplayCutout().getSafeInsetTop();
                safeInsets[1] = insets.getDisplayCutout().getSafeInsetRight();
            } else {
                safeInsets[0] = safeInsets[1] = 0;
            }
            place.run();
            return insets;
        });
        overlay.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        overlay.requestApplyInsets();
        place.run();

        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setVisibility(View.GONE);
        actions.setPadding(dp(activity, 9), dp(activity, 9), dp(activity, 9), dp(activity, 9));
        GradientDrawable background = surface(activity, 0xf6091921, 10);
        background.setStroke(dp(activity, 1), 0x85467982);
        actions.setBackground(background);
        actions.setClickable(true);
        LinearLayout.LayoutParams cardSlot = new LinearLayout.LayoutParams(dp(activity, 203), -2);
        cardSlot.rightMargin = dp(activity, 5);
        overlay.addView(actions, cardSlot);

        AssistantDot toggle = new AssistantDot(activity);
        toggle.setId(DOT_ID);
        toggle.setFocusable(false);
        overlay.addView(toggle, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));

        TextView heading = new TextView(activity);
        heading.setText(activity.getString(R.string.port_assistant_title));
        heading.setLetterSpacing(.06f);
        heading.setTextColor(0xff90bec3);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setTextSize(13);
        heading.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        heading.setPadding(dp(activity, 7), 0, 0, 0);
        actions.addView(heading, new LinearLayout.LayoutParams(-1, dp(activity, 29)));

        Button skip = action(activity, activity.getString(R.string.port_skip_hold));
        skip.setFocusable(false);
        skip.setEnabled(false);
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1, dp(activity, 48));
        row.bottomMargin = dp(activity, 5);
        Button tree = action(activity, activity.getString(R.string.port_open_tree));
        tree.setFocusable(false);
        tree.setTextColor(0xff8df2dd);
        tree.setTypeface(Typeface.DEFAULT_BOLD);
        tree.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3076ecd7),
                surface(activity, 0xff143a40, 6), null));
        toggle.tree = tree;
        toggle.skip = skip;
        actions.addView(tree, row);
        actions.addView(skip, new LinearLayout.LayoutParams(-1, dp(activity, 48)));
        Dialog[] story = {null};
        BiConsumer<CampaignCheckpoint.Target, Dialog> jump = (target, loadingDialog) -> {
            story[0] = null;
            collapse(activity);
            if (tryWarmJump.test(target, loadingDialog)) return;
            if (requireHistory && !CampaignCheckpoint.canReplay(activity, target)) {
                loadingDialog.dismiss();
                Toast.makeText(activity, R.string.port_seen_required, Toast.LENGTH_LONG).show();
                return;
            }
            loadingDialog.dismiss();
            if (CampaignCheckpoint.remainingLoadMs(target.startedAt) == 0) {
                Toast.makeText(activity, activity.getString(R.string.port_timed_out),
                        Toast.LENGTH_LONG).show();
                return;
            }
            activity.setResult(Activity.RESULT_OK, new Intent().putExtra(NODE, target.node)
                    .putExtra(CampaignCheckpoint.EVENT_EXTRA, target.event)
                    .putExtra(CampaignCheckpoint.STORY_START_EXTRA, target.startedAt)
                    .putExtra(ENGINE_PID, Process.myPid()));
            // The guest runtime lives in :campaign. Finish the activity first so Android
            // delivers the jump to the launcher before retiring this engine process.
            activity.finish();
            activity.overridePendingTransition(0, 0);
            Process.killProcess(Process.myPid());
        };
        tree.setOnClickListener(view -> {
            if (story[0] == null) story[0] = CampaignCanvas.create(activity, jump, requireHistory);
            if (story[0] != null) {
                collapse(activity);
                CampaignCanvas.show(activity, story[0]);
            }
        });

        Runnable monitor = new Runnable() {
            @Override public void run() {
                if (!actions.isShown() || !overlay.isAttachedToWindow() || activity.isFinishing()) {
                    return;
                }
                if (!skip.isPressed()) skip.setEnabled(skip(false));
                skip.postDelayed(this, 150);
            }
        };
        Consumer<Boolean> setExpanded = open -> {
            actions.setVisibility(open ? View.VISIBLE : View.GONE);
            toggle.setExpanded(open);
            if (activity instanceof Ownership) ((Ownership) activity).onAssistantChanged(open);
            toggle.skipDevice = -1;
            skip.removeCallbacks(monitor);
            if (open) monitor.run();
        };
        toggle.setOnClickListener(view -> setExpanded.accept(actions.getVisibility() != View.VISIBLE));
        skip.setOnClickListener(view -> Toast.makeText(activity,
                activity.getString(R.string.port_skip_hint),
                Toast.LENGTH_SHORT).show());
        boolean[] holdHandled = {false};
        boolean[] holdInside = {false};
        int touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        skip.setOnLongClickListener(view -> {
            holdHandled[0] = true;
            boolean queued = skip(true);
            Log.i("HLEIG-ASSISTANT", "skip request queued=" + queued);
            if (queued) setExpanded.accept(false);
            return true;
        });
        skip.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                holdHandled[0] = false;
                holdInside[0] = true;
            }
            holdInside[0] &= event.getX() >= -touchSlop && event.getY() >= -touchSlop
                    && event.getX() < view.getWidth() + touchSlop
                    && event.getY() < view.getHeight() + touchSlop;
            if (action != MotionEvent.ACTION_UP || !holdInside[0] || holdHandled[0]
                    || event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout()) {
                return false;
            }
            // DOWN and UP can reach the UI thread together when rendering stalls.
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            view.onTouchEvent(cancel);
            cancel.recycle();
            view.performLongClick();
            return true;
        });
    }

    public interface Ownership {
        void onAssistantChanged(boolean visible);
    }

    public static boolean expanded(Activity activity) {
        AssistantDot dot = activity.findViewById(DOT_ID);
        return dot != null && dot.expanded;
    }

    public static boolean toggle(Activity activity) {
        AssistantDot dot = activity.findViewById(DOT_ID);
        return dot != null && dot.performClick();
    }

    public static boolean handlePad(Activity activity, KeyEvent event) {
        AssistantDot dot = activity.findViewById(DOT_ID);
        if (dot == null || !dot.expanded) return false;
        if (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_X) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                dot.skipDevice = event.getDeviceId();
                dot.skipAt = event.getEventTime();
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                boolean held = !event.isCanceled() && event.getDeviceId() == dot.skipDevice
                        && event.getEventTime() - dot.skipAt >= ViewConfiguration.getLongPressTimeout();
                dot.skipDevice = -1;
                if (dot.skip.isEnabled()) {
                    if (held) dot.skip.performLongClick();
                    else dot.skip.performClick();
                }
            }
            return true;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() > 0) return true;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_B:
                collapse(activity);
                break;
            case KeyEvent.KEYCODE_BUTTON_A:
                dot.tree.performClick();
                break;
            default:
                break;
        }
        return true;
    }

    public static boolean collapse(Activity activity) {
        AssistantDot dot = activity.findViewById(DOT_ID);
        return dot != null && dot.expanded && dot.performClick();
    }

    private static final class AssistantDot extends Button {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean expanded;
        private Button tree;
        private Button skip;
        private int skipDevice = -1;
        private long skipAt;

        AssistantDot(Context context) {
            super(context);
            setBackground(null);
            setContentDescription(context.getString(R.string.port_open_assistant));
            setSoundEffectsEnabled(false);
        }

        void setExpanded(boolean open) {
            expanded = open;
            setContentDescription(open ? getContext().getString(R.string.port_hide_assistant)
                    : getContext().getString(R.string.port_open_assistant));
            invalidate();
        }

        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float centerX = getWidth() / 2f;
            float centerY = getHeight() / 2f;
            float radius = dp(getContext(), 15);
            boolean active = expanded || isPressed() || isFocused();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(active ? 0xe92b3545 : 0x69323c4a);
            canvas.drawCircle(centerX, centerY, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(getContext(), 1));
            paint.setColor(active ? 0xcde1ebf7 : 0x7ddce8f4);
            canvas.drawCircle(centerX, centerY, radius - 0.5f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(active ? 0xfff1f5fa : 0x98f1f5fa);
            if (expanded) {
                float half = dp(getContext(), 4);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeWidth(dp(getContext(), 2));
                canvas.drawLine(centerX - half, centerY - half, centerX + half, centerY + half, paint);
                canvas.drawLine(centerX + half, centerY - half, centerX - half, centerY + half, paint);
            } else {
                canvas.drawCircle(centerX, centerY, dp(getContext(), 5), paint);
            }
        }
    }

    private static final int LOADING_ID = View.generateViewId();
    private static final int[] JUMP_STAGES = {
            R.string.port_jump_prepare, R.string.port_jump_switch,
            R.string.port_jump_open, R.string.port_jump_wait, R.string.port_jump_ready
    };

    private static final class JumpProgress extends FrameLayout {
        ProgressBar progress;
        TextView status;
        long startedAt;
        int stage;
        final Runnable update = new Runnable() {
            @Override public void run() {
                int remaining = CampaignCheckpoint.remainingLoadMs(startedAt);
                int seconds = (remaining + 999) / 1000;
                String description = getContext().getString(JUMP_STAGES[stage]);
                if (stage < JUMP_STAGES.length - 1) {
                    description = getContext().getString(R.string.port_jump_timeout, description, seconds);
                }
                if (!description.contentEquals(status.getText())) status.setText(description);
                if (remaining > 0 && stage < JUMP_STAGES.length - 1 && isAttachedToWindow()) {
                    postDelayed(this, 100);
                }
            }
        };

        JumpProgress(Context context) {
            super(context);
        }

        void advance(int observed, long start) {
            startedAt = start;
            stage = Math.max(stage, Math.min(JUMP_STAGES.length - 1, observed));
            progress.setIndeterminate(false);
            progress.setProgress(stage);
            status.setVisibility(VISIBLE);
            removeCallbacks(update);
            update.run();
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(update);
            super.onDetachedFromWindow();
        }
    }

    public static void setJumpLoadingStage(View scope, int stage, long startedAt) {
        View loading = scope.findViewById(LOADING_ID);
        if (loading instanceof JumpProgress) ((JumpProgress) loading).advance(stage, startedAt);
    }

    static FrameLayout jumpLoading(Activity activity, String node) {
        JumpProgress loading = new JumpProgress(activity);
        loading.setId(LOADING_ID);
        loading.setBackgroundColor(0xff08161c);
        loading.setClickable(true);

        LinearLayout message = new LinearLayout(activity);
        message.setOrientation(LinearLayout.VERTICAL);
        message.setGravity(Gravity.CENTER);
        TextView title = new TextView(activity);
        title.setText(activity.getString(R.string.port_loading));
        title.setGravity(Gravity.CENTER);
        title.setTextColor(0xffebf1fa);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setTextSize(23);
        message.addView(title);
        TextView target = new TextView(activity);
        target.setText(activity.getString(R.string.port_destination, node));
        target.setGravity(Gravity.CENTER);
        target.setTextColor(0xffa6bed0);
        target.setTextSize(14);
        target.setPadding(0, dp(activity, 7), 0, dp(activity, 14));
        message.addView(target);
        ProgressBar progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(JUMP_STAGES.length - 1);
        progress.setProgressTintList(ColorStateList.valueOf(0xff7ae4d3));
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(0xff7ae4d3));
        message.addView(progress, new LinearLayout.LayoutParams(dp(activity, 160), dp(activity, 5)));
        loading.progress = progress;
        TextView status = new TextView(activity);
        status.setGravity(Gravity.CENTER);
        status.setTextColor(0xffa6bed0);
        status.setTextSize(12);
        status.setPadding(0, dp(activity, 8), 0, 0);
        status.setVisibility(View.GONE);
        message.addView(status, new LinearLayout.LayoutParams(-1, -2));
        loading.status = status;
        // Measure all translated stages against the available screen, not the
        // progress bar's 160dp width. A wrap-content parent can clip the timer.
        message.setPadding(dp(activity, 16), 0, dp(activity, 16), 0);
        loading.addView(message, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        TextView credit = new TextView(activity);
        credit.setText(R.string.port_signature);
        credit.setTextSize(12);
        credit.setTextColor(0x9fb4c9dd);
        FrameLayout.LayoutParams signature = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        signature.setMarginEnd(dp(activity, 25));
        signature.bottomMargin = dp(activity, 19);
        loading.addView(credit, signature);
        return loading;
    }

    public static void dismissJumpLoading(Activity activity) {
        View loading = activity.findViewById(LOADING_ID);
        if (loading != null && loading.getParent() instanceof ViewGroup) {
            ((ViewGroup) loading.getParent()).removeView(loading);
        }
    }

    public static void showJumpLoading(Activity activity, String node) {
        activity.addContentView(jumpLoading(activity, node), new ViewGroup.LayoutParams(-1, -1));
    }

    public static void resumeJump(Activity activity, Intent result, Predicate<CampaignCheckpoint.Target> launch) {
        if (result == null || result.getStringExtra(NODE) == null) return;
        String node = result.getStringExtra(NODE);
        CampaignCheckpoint.Target target = new CampaignCheckpoint.Target(node,
                result.getStringExtra(CampaignCheckpoint.EVENT_EXTRA),
                result.getLongExtra(CampaignCheckpoint.STORY_START_EXTRA, SystemClock.elapsedRealtime()));
        int engine = result.getIntExtra(ENGINE_PID, -1);
        ActivityManager manager = activity.getSystemService(ActivityManager.class);
        Handler main = new Handler(Looper.getMainLooper());
        long deadline = SystemClock.uptimeMillis() + 10_000;
        FrameLayout loading = jumpLoading(activity, node);
        activity.addContentView(loading, new ViewGroup.LayoutParams(-1, -1));
        main.post(new Runnable() {
            @Override public void run() {
                if (activity.isFinishing() || activity.isDestroyed() || !loading.isAttachedToWindow()) return;
                if (CampaignCheckpoint.remainingLoadMs(target.startedAt) == 0) {
                    dismissJumpLoading(activity);
                    Toast.makeText(activity, activity.getString(R.string.port_timed_out),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
                boolean running = processes != null && processes.stream().anyMatch(p ->
                        p.pid == engine && p.processName.equals(activity.getPackageName() + ":campaign"));
                if (!running) {
                    if (!launch.test(target)) dismissJumpLoading(activity);
                } else if (SystemClock.uptimeMillis() < deadline) {
                    main.postDelayed(this, 100);
                } else {
                    dismissJumpLoading(activity);
                    Toast.makeText(activity, activity.getString(R.string.port_closing), Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private static GradientDrawable surface(Context context, int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radius));
        return drawable;
    }

    private static Button action(Activity activity, String title) {
        Button button = new Button(activity);
        button.setText(title);
        button.setSingleLine();
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        button.setTextColor(new ColorStateList(
                new int[][] { new int[] { -android.R.attr.state_enabled }, new int[0] },
                new int[] { 0xff8c9ca5, 0xfff0f5fb }));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x407aaddd),
                surface(activity, 0xff162831, 6), null));
        button.setPadding(dp(activity, 10), 0, dp(activity, 8), 0);
        return button;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static boolean skip(boolean request) {
        try {
            return nativeSkip(request);
        } catch (UnsatisfiedLinkError notLoadedYet) {
            return false;
        }
    }

    private static native boolean nativeSkip(boolean request);
}
