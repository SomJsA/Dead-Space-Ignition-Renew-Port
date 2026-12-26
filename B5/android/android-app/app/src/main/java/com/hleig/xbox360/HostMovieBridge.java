package com.hleig.xbox360;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RelativeLayout;
import android.widget.TextView;
import java.io.File;

/** Host playback for pre-rendered Bink movies converted to MP4. */
public final class HostMovieBridge {
    private static final String TAG = "HLEIG-HOSTMOVIE";
    private static final int STATE_IDLE = 0;
    private static final int STATE_PLAYING = 1;
    private static final int STATE_FINISHED = 2;
    private static final int STATE_SKIP_REQUESTED = 3;
    private static final int STATE_ERROR = -1;

    private static final Object LOCK = new Object();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static volatile Presentation presentation;
    private static PendingMovie pendingMovie;
    private static String pendingSkip;
    private static TextureView movieView;
    private static TextView subtitleView;
    private static MediaPlayer mediaPlayer;
    private static Surface movieSurface;
    private static SubtitleTrack subtitleTrack;
    private static Runnable subtitleTicker;
    private static volatile int state = STATE_IDLE;
    private static int generation;
    private static volatile boolean hostMovieEnabled;
    private static volatile boolean subtitlesEnabled;
    private static volatile String subtitleLanguage = SubtitleTrack.LANGUAGE_SYSTEM;
    private static volatile String deviceLanguageTag = "";
    private static boolean ownerPaused;
    private static boolean playerPrepared;

    private HostMovieBridge() {}

    private static final class Presentation {
        final Activity owner;
        final RelativeLayout layer;
        final File dataRoot;
        final boolean hostSchedulesPlayback;

        Presentation(Activity owner, RelativeLayout layer, File dataRoot,
                boolean hostSchedulesPlayback) {
            this.owner = owner;
            this.layer = layer;
            this.dataRoot = dataRoot;
            this.hostSchedulesPlayback = hostSchedulesPlayback;
        }
    }

    private static final class PendingMovie {
        final File file;
        final int token;

        PendingMovie(File file, int token) {
            this.file = file;
            this.token = token;
        }
    }

    public static void attach(Activity owner, RelativeLayout root, File dataRoot) {
        attach(owner, root, dataRoot, false);
    }

    public static void attach(Activity owner, RelativeLayout root, File dataRoot,
            boolean hostSchedulesPlayback) {
        synchronized (LOCK) {
            ownerPaused = false;
            pendingMovie = null;
            pendingSkip = null;
            presentation = new Presentation(owner, root, dataRoot, hostSchedulesPlayback);
        }
    }

    public static int pendingMovieToken(Activity owner) {
        synchronized (LOCK) {
            return presentation != null && presentation.owner == owner && pendingMovie != null
                    ? pendingMovie.token : 0;
        }
    }

    public static boolean playPendingMovie(Activity owner, int token) {
        return !dispatchPendingMovie(owner, token).isEmpty();
    }

    public static String dispatchPendingMovie(Activity owner, int token) {
        synchronized (LOCK) {
            Presentation current = presentation;
            if (current == null || current.owner != owner || pendingMovie == null
                    || pendingMovie.token != token || token != generation || state != STATE_PLAYING) {
                return "";
            }
            File movie = pendingMovie.file;
            String name = movie.getName();
            pendingMovie = null;
            Log.i(TAG, "Host dispatched token=" + token + " movie=" + name);
            MAIN_HANDLER.post(() -> play(current, movie, token));
            return name;
        }
    }

    public static void cancelScheduledPlayback(Activity owner) {
        synchronized (LOCK) {
            if (presentation != null && presentation.owner == owner
                    && presentation.hostSchedulesPlayback && state == STATE_PLAYING) {
                stop();
            }
        }
    }

    public static void configure(
            boolean enableHostMovie,
            boolean enableSubtitles,
            String languageTag,
            String capturedDeviceLanguageTag) {
        hostMovieEnabled = enableHostMovie;
        subtitlesEnabled = enableSubtitles;
        subtitleLanguage = languageTag;
        deviceLanguageTag = capturedDeviceLanguageTag;
    }

    public static boolean isHostMovieEnabled() {
        return hostMovieEnabled;
    }

    public static int getStateForNative() {
        synchronized (LOCK) {
            return pendingSkip == null ? state : STATE_SKIP_REQUESTED;
        }
    }

    public static void finishSkipForNative() {
        synchronized (LOCK) {
            if (pendingSkip != null) finish(generation, STATE_FINISHED, pendingSkip);
        }
    }

    public static boolean requestControllerSkip(Activity owner) {
        synchronized (LOCK) {
            Presentation current = presentation;
            if (current == null || current.owner != owner || !current.hostSchedulesPlayback
                    || state != STATE_PLAYING) {
                return false;
            }
            requestSkip(current, generation, "controller skip");
            return true;
        }
    }

    public static void detach(Activity owner) {
        synchronized (LOCK) {
            if (presentation == null || presentation.owner != owner) return;
            presentation = null;
            stop();
        }
    }

    static void stop() {
        final int token;
        synchronized (LOCK) {
            token = ++generation;
            pendingMovie = null;
            pendingSkip = null;
            state = STATE_ERROR;
            LOCK.notifyAll();
        }
        releaseAfterFinish(token);
    }

    public static void setPaused(Activity owner, boolean paused) {
        MAIN_HANDLER.post(() -> {
            Presentation current = presentation;
            if (current == null || current.owner != owner || ownerPaused == paused) return;
            ownerPaused = paused;
            final int token;
            synchronized (LOCK) {
                if (state != STATE_PLAYING || !playerPrepared || mediaPlayer == null) return;
                token = generation;
            }
            if (paused) {
                mediaPlayer.pause();
                stopSubtitleTicker();
            } else {
                mediaPlayer.start();
                startSubtitleTicker(token, mediaPlayer);
            }
        });
    }

    public static boolean start(String movieName) {
        Presentation current = presentation;
        if (current == null) {
            return false;
        }
        if (HostMoviePolicy.requiresGuestCompositing(movieName)) {
            Log.i(TAG, "Guest compositing required for background movie: "
                    + movieName);
            return false;
        }
        String baseName = movieBaseName(movieName) + ".mp4";
        File movie = findMovieFile(current, baseName);
        if (movie == null) {
            Log.w(TAG, "Host movie not staged: " + baseName);
            return false;
        }

        final int token;
        synchronized (LOCK) {
            if (presentation != current) return false;
            token = ++generation;
            pendingSkip = null;
            state = STATE_PLAYING;
            Log.i(TAG, "Staging " + movie + " token=" + token);
            if (current.hostSchedulesPlayback) {
                pendingMovie = new PendingMovie(movie, token);
                return true;
            }
        }
        MAIN_HANDLER.post(() -> play(current, movie, token));
        return true;
    }

    public static boolean startAndWait(String movieName) {
        if (!start(movieName)) {
            return false;
        }
        synchronized (LOCK) {
            long deadline = System.currentTimeMillis() + 120_000;
            while (state == STATE_PLAYING) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    stop();
                    break;
                }
                try {
                    LOCK.wait(remaining);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    stop();
                    break;
                }
            }
            return state == STATE_FINISHED;
        }
    }

    private static String movieBaseName(String movieName) {
        String normalized = movieName.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        if (slash >= 0) {
            normalized = normalized.substring(slash + 1);
        }
        int dot = normalized.lastIndexOf('.');
        return dot > 0 ? normalized.substring(0, dot) : normalized;
    }

    private static File findMovieFile(Presentation current, String name) {
        File bundledMovies = new File(current.dataRoot, "host_movies");
        File bundled = new File(bundledMovies, name);
        if (bundled.isFile()) {
            return bundled;
        }
        File[] matches = bundledMovies.listFiles(
                (directory, filename) -> filename.equalsIgnoreCase(name));
        if (matches != null && matches.length == 1 && matches[0].isFile()) {
            return matches[0];
        }
        File externalBase = current.owner.getExternalFilesDir(null);
        if (externalBase != null) {
            File external = new File(new File(externalBase, "host_movies"), name);
            if (external.isFile()) {
                return external;
            }
        }
        File privateMovie = new File(new File(current.owner.getFilesDir(), "host_movies"), name);
        return privateMovie.isFile() ? privateMovie : null;
    }

    private static void play(Presentation current, File movie, int token) {
        synchronized (LOCK) {
            if (token != generation || state != STATE_PLAYING) {
                return;
            }
        }
        if (presentation != current) {
            finish(token, STATE_ERROR, "No movie presentation view");
            return;
        }

        Activity owner = current.owner;
        RelativeLayout root = current.layer;
        releasePlayer();
        TextureView view = new TextureView(owner);
        view.setOpaque(true);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setOnTouchListener((unused, event) -> {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                requestSkip(current, token, "touch skip");
            }
            return true;
        });
        view.setOnKeyListener((unused, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) {
                return false;
            }
            if (keyCode == KeyEvent.KEYCODE_BUTTON_A
                    || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                    || keyCode == KeyEvent.KEYCODE_ENTER
                    || keyCode == KeyEvent.KEYCODE_SPACE) {
                requestSkip(current, token, "key skip");
                return true;
            }
            return false;
        });
        movieView = view;

        TextView subtitles = new TextView(owner);
        subtitles.setTextColor(Color.WHITE);
        subtitles.setTextSize(18);
        File storyFont = new File(current.dataRoot,
                "fonts/SweiShearSansCJKsc-Regular-story.ttf");
        if (storyFont.isFile()) {
            try {
                subtitles.setTypeface(android.graphics.Typeface.createFromFile(storyFont));
            } catch (RuntimeException error) {
                Log.w(TAG, "Cannot load story font", error);
            }
        }
        subtitles.setGravity(android.view.Gravity.CENTER);
        subtitles.setPadding(dp(owner, 16), dp(owner, 8), dp(owner, 16), dp(owner, 8));
        subtitles.setShadowLayer(dp(owner, 3), 0, dp(owner, 1), Color.BLACK);
        subtitles.setVisibility(View.GONE);
        subtitles.setClickable(false);
        RelativeLayout.LayoutParams subtitleLayout = new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT);
        subtitleLayout.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        subtitleLayout.setMargins(dp(owner, 42), 0, dp(owner, 42), dp(owner, 28));
        root.addView(subtitles, subtitleLayout);
        subtitleView = subtitles;

        view.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(
                    SurfaceTexture texture, int width, int height) {
                if (movieView != view) return;
                movieSurface = new Surface(texture);
                preparePlayer(owner, movie, token, movieSurface);
            }

            @Override
            public void onSurfaceTextureSizeChanged(
                    SurfaceTexture texture, int width, int height) {}

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
                if (movieView == view) releaseSurface();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture texture) {}
        });
        root.addView(view, new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.MATCH_PARENT));
        subtitles.bringToFront();
        view.requestFocus();
    }

    private static void preparePlayer(
            Activity owner,
            File movie,
            int token,
            Surface surface) {
        synchronized (LOCK) {
            if (token != generation || state != STATE_PLAYING) {
                return;
            }
        }
        try {
            MediaPlayer player = new MediaPlayer();
            mediaPlayer = player;
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build());
            player.setDataSource(movie.getAbsolutePath());
            player.setSurface(surface);
            player.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT);
            if (subtitlesEnabled) {
                subtitleTrack = SubtitleTrack.load(
                        movie, subtitleLanguage, deviceLanguageTag);
                Log.i(TAG, "Subtitle track="
                        + (subtitleTrack == null ? "missing" : "loaded")
                        + " language=" + subtitleLanguage);
            } else {
                subtitleTrack = null;
            }
            player.setOnPreparedListener(prepared -> {
                synchronized (LOCK) {
                    if (token != generation || state != STATE_PLAYING) {
                        return;
                    }
                }
                playerPrepared = true;
                Log.i(TAG, "Prepared token=" + token + " duration=" + prepared.getDuration());
                if (!ownerPaused) {
                    prepared.start();
                    Log.i(TAG, "Playing token=" + token + " duration=" + prepared.getDuration());
                    startSubtitleTicker(token, prepared);
                }
            });
            player.setOnCompletionListener(completed -> {
                synchronized (LOCK) {
                    if (token == generation && state == STATE_PLAYING && pendingSkip == null &&
                            !ownerPaused && mediaPlayer == completed && movieView != null &&
                            movieView.isShown() && owner.hasWindowFocus()) {
                        CampaignCheckpoint.recordXboxMovie(owner, movie.getName());
                    }
                }
                finish(token, STATE_FINISHED, "completed");
            });
            player.setOnErrorListener((failed, what, extra) -> {
                Log.e(TAG, "MediaPlayer error what=" + what + " extra=" + extra);
                finish(token, STATE_ERROR, "media error");
                return true;
            });
            player.prepareAsync();
        } catch (Exception error) {
            Log.e(TAG, "MediaPlayer setup failed", error);
            finish(token, STATE_ERROR, error.toString());
        }
    }

    private static void requestSkip(Presentation current, int token, String reason) {
        if (!current.hostSchedulesPlayback) {
            finish(token, STATE_FINISHED, reason);
            return;
        }
        synchronized (LOCK) {
            if (token == generation && state == STATE_PLAYING && pendingSkip == null) {
                pendingSkip = reason;
                Log.i(TAG, "Skip requested token=" + token + " reason=" + reason);
            }
        }
    }

    private static void finish(int token, int finalState, String reason) {
        synchronized (LOCK) {
            if (token != generation || state != STATE_PLAYING) {
                return;
            }
            pendingSkip = null;
            state = finalState;
            LOCK.notifyAll();
        }
        Log.i(TAG, "Finished state=" + finalState + " reason=" + reason);
        releaseAfterFinish(token);
    }

    private static void releaseAfterFinish(int token) {
        MAIN_HANDLER.post(() -> {
            synchronized (LOCK) {
                if (token != generation) return;
            }
            releasePlayer();
        });
    }

    private static void releasePlayer() {
        stopSubtitleTicker();
        playerPrepared = false;
        MediaPlayer player = mediaPlayer;
        mediaPlayer = null;
        if (player != null) {
            player.release();
        }
        releaseSurface();
        TextView subtitles = subtitleView;
        subtitleView = null;
        if (subtitles != null) {
            ViewGroup parent = (ViewGroup) subtitles.getParent();
            if (parent != null) {
                parent.removeView(subtitles);
            }
        }
        TextureView view = movieView;
        movieView = null;
        if (view != null) {
            ViewGroup root = (ViewGroup) view.getParent();
            if (root != null) {
                root.removeView(view);
                root.requestFocus();
            }
        }
    }

    private static void startSubtitleTicker(int token, MediaPlayer player) {
        stopSubtitleTicker();
        if (subtitleTrack == null || subtitleView == null) {
            return;
        }
        TextView view = subtitleView;
        subtitleTicker = new Runnable() {
            private String visibleText;

            @Override
            public void run() {
                synchronized (LOCK) {
                    if (token != generation || state != STATE_PLAYING) {
                        return;
                    }
                }
                String text = subtitleTrack.textAt(player.getCurrentPosition());
                if (TextUtils.isEmpty(text)) {
                    text = null;
                }
                if (!TextUtils.equals(visibleText, text)) {
                    boolean wasVisible = visibleText != null;
                    visibleText = text;
                    if (text != null) {
                        view.setText(text);
                        if (!wasVisible) {
                            view.setVisibility(View.VISIBLE);
                        }
                    } else {
                        view.setVisibility(View.GONE);
                    }
                }
                MAIN_HANDLER.postDelayed(this, 100);
            }
        };
        MAIN_HANDLER.post(subtitleTicker);
    }

    private static void stopSubtitleTicker() {
        if (subtitleTicker != null) {
            MAIN_HANDLER.removeCallbacks(subtitleTicker);
            subtitleTicker = null;
        }
        if (subtitleView != null) {
            subtitleView.setVisibility(View.GONE);
        }
    }

    private static void releaseSurface() {
        if (movieSurface != null) {
            movieSurface.release();
            movieSurface = null;
        }
    }

    private static int dp(Activity owner, int value) {
        return Math.round(value * owner.getResources().getDisplayMetrics().density);
    }
}
