package vn.local.tubepocket.playback;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.ui.PlayerView;

import vn.local.tubepocket.R;

public final class FloatingPlayerOverlay {
    public interface Callbacks {
        void onExpandRequested();
        void onAudioOnlyToggled(boolean audioOnly);
        void onCloseRequested();
    }

    private static final String PREFS = "tubepocket_overlay";
    private static final String KEY_WIDTH = "width_px";
    private static final String KEY_X = "pos_x";
    private static final String KEY_Y = "pos_y";
    private static final long AUTO_HIDE_CONTROLS_MS = 3500L;

    private final Context context;
    private final WindowManager windowManager;
    private final SharedPreferences prefs;
    private final Callbacks callbacks;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private View rootView;
    private PlayerView playerView;
    private View controlsOverlay;
    private View audioBar;
    private TextView audioTitle;
    private ImageButton btnPlayPause;
    private ImageButton btnAudioPlayPause;
    private View resizeHandle;
    private WindowManager.LayoutParams layoutParams;
    private Player attachedPlayer;

    private float aspectRatio = 16f / 9f;
    private boolean showing;
    private boolean controlsVisible;
    private boolean audioOnlyMode;
    private int savedVideoWidthPx;
    private String currentTitle = "Audio Only";

    private final Runnable hideControlsRunnable = () -> setControlsVisible(false);

    private final Player.Listener playerListener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int playbackState) {
            updateKeepScreenOn();
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            updatePlayPauseIcon();
            updateKeepScreenOn();
        }

        @Override
        public void onVideoSizeChanged(@NonNull VideoSize videoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                float raw = (float) videoSize.width / (float) videoSize.height;
                aspectRatio = clamp(raw, 9f / 21f, 2.4f);
                if (showing && !audioOnlyMode) {
                    applySize(layoutParams.width);
                }
            }
        }
    };

    public FloatingPlayerOverlay(@NonNull Context context, @NonNull Callbacks callbacks) {
        this.context = context.getApplicationContext();
        this.windowManager = (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.callbacks = callbacks;
    }

    public boolean isShowing() {
        return showing;
    }

    @SuppressLint("ClickableViewAccessibility")
    public void show(@NonNull Player player, boolean audioOnly, @Nullable String title) {
        if (title != null && !title.isEmpty()) {
            currentTitle = title;
        }
        if (showing) {
            attachPlayer(player);
            applyAudioOnlyUi(audioOnly, title, true);
            return;
        }

        LayoutInflater inflater = LayoutInflater.from(context);
        rootView = inflater.inflate(R.layout.overlay_floating_player, null);
        playerView = rootView.findViewById(R.id.overlay_player_view);
        controlsOverlay = rootView.findViewById(R.id.overlay_controls);
        audioBar = rootView.findViewById(R.id.overlay_audio_bar);
        audioTitle = rootView.findViewById(R.id.overlay_audio_title);
        btnPlayPause = rootView.findViewById(R.id.overlay_play_pause);
        btnAudioPlayPause = rootView.findViewById(R.id.overlay_audio_play_pause);
        resizeHandle = rootView.findViewById(R.id.overlay_resize_handle);

        ImageButton btnRewind = rootView.findViewById(R.id.overlay_rewind);
        ImageButton btnForward = rootView.findViewById(R.id.overlay_forward);
        View btnAudioOnly = rootView.findViewById(R.id.overlay_audio_only);
        ImageButton btnExpand = rootView.findViewById(R.id.overlay_expand);
        ImageButton btnClose = rootView.findViewById(R.id.overlay_close);

        ImageButton btnAudioRewind = rootView.findViewById(R.id.overlay_audio_rewind);
        ImageButton btnAudioForward = rootView.findViewById(R.id.overlay_audio_forward);
        View btnToVideo = rootView.findViewById(R.id.overlay_audio_to_video);
        ImageButton btnAudioExpand = rootView.findViewById(R.id.overlay_audio_expand);
        ImageButton btnAudioClose = rootView.findViewById(R.id.overlay_audio_close);

        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        int screenWidth = metrics.widthPixels;
        int minWidth = dpToPx(160);
        int maxWidth = (int) (screenWidth * 0.95f);
        int defaultWidth = clamp((int) (screenWidth * 0.62f), minWidth, maxWidth);
        savedVideoWidthPx = clamp(prefs.getInt(KEY_WIDTH, defaultWidth), minWidth, maxWidth);
        int savedHeight = computeHeight(savedVideoWidthPx);

        int defaultX = Math.max(0, (screenWidth - savedVideoWidthPx) / 2);
        int defaultY = dpToPx(72);

        layoutParams = new WindowManager.LayoutParams(
                savedVideoWidthPx,
                savedHeight,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        layoutParams.gravity = Gravity.TOP | Gravity.START;
        layoutParams.x = clamp(prefs.getInt(KEY_X, defaultX), 0, Math.max(0, screenWidth - savedVideoWidthPx));
        layoutParams.y = clamp(prefs.getInt(KEY_Y, defaultY), 0, Math.max(0, metrics.heightPixels - savedHeight));

        setupGestures();
        setupResizeHandle();

        View.OnClickListener playPauseClick = v -> {
            if (attachedPlayer == null) return;
            if (attachedPlayer.isPlaying()) {
                attachedPlayer.pause();
            } else {
                attachedPlayer.play();
            }
            if (!audioOnlyMode) scheduleAutoHide();
        };
        View.OnClickListener rewindClick = v -> {
            if (attachedPlayer != null) {
                attachedPlayer.seekTo(Math.max(0L, attachedPlayer.getCurrentPosition() - 10_000L));
            }
            if (!audioOnlyMode) scheduleAutoHide();
        };
        View.OnClickListener forwardClick = v -> {
            if (attachedPlayer != null) {
                long duration = attachedPlayer.getDuration();
                long target = attachedPlayer.getCurrentPosition() + 10_000L;
                if (duration > 0) target = Math.min(duration, target);
                attachedPlayer.seekTo(target);
            }
            if (!audioOnlyMode) scheduleAutoHide();
        };

        btnPlayPause.setOnClickListener(playPauseClick);
        btnRewind.setOnClickListener(rewindClick);
        btnForward.setOnClickListener(forwardClick);
        btnAudioOnly.setOnClickListener(v -> callbacks.onAudioOnlyToggled(true));
        btnExpand.setOnClickListener(v -> callbacks.onExpandRequested());
        btnClose.setOnClickListener(v -> callbacks.onCloseRequested());

        btnAudioPlayPause.setOnClickListener(playPauseClick);
        btnAudioRewind.setOnClickListener(rewindClick);
        btnAudioForward.setOnClickListener(forwardClick);
        btnToVideo.setOnClickListener(v -> callbacks.onAudioOnlyToggled(false));
        btnAudioExpand.setOnClickListener(v -> callbacks.onExpandRequested());
        btnAudioClose.setOnClickListener(v -> callbacks.onCloseRequested());

        attachPlayer(player);
        applyAudioOnlyUi(audioOnly, title, false);
        windowManager.addView(rootView, layoutParams);
        showing = true;
        if (!audioOnlyMode) {
            setControlsVisible(true);
        }
        updatePlayPauseIcon();
        updateKeepScreenOn();
    }

    public void attachPlayer(@NonNull Player player) {
        if (attachedPlayer != null && attachedPlayer != player) {
            attachedPlayer.removeListener(playerListener);
        }
        attachedPlayer = player;
        player.addListener(playerListener);
        VideoSize size = player.getVideoSize();
        if (size.width > 0 && size.height > 0) {
            aspectRatio = clamp((float) size.width / (float) size.height, 9f / 21f, 2.4f);
            if (showing && !audioOnlyMode) applySize(layoutParams.width);
        }
        if (playerView != null && !audioOnlyMode) {
            playerView.setPlayer(player);
        }
        updatePlayPauseIcon();
        updateKeepScreenOn();
    }

    private void updateKeepScreenOn() {
        if (!showing || rootView == null || layoutParams == null) return;
        boolean keepOn = !audioOnlyMode && attachedPlayer != null
                && (attachedPlayer.isPlaying()
                        || (attachedPlayer.getPlayWhenReady()
                                && attachedPlayer.getPlaybackState() == Player.STATE_BUFFERING));
        int nextFlags = keepOn
                ? (layoutParams.flags | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                : (layoutParams.flags & ~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (nextFlags != layoutParams.flags) {
            layoutParams.flags = nextFlags;
            try {
                windowManager.updateViewLayout(rootView, layoutParams);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public void setAudioOnlyMode(boolean audioOnly, @Nullable String title) {
        if (title != null && !title.isEmpty()) {
            currentTitle = title;
        }
        if (!showing) {
            audioOnlyMode = audioOnly;
            return;
        }
        applyAudioOnlyUi(audioOnly, title, true);
    }

    private void applyAudioOnlyUi(boolean audioOnly, @Nullable String title, boolean updateWindow) {
        audioOnlyMode = audioOnly;
        if (title != null && !title.isEmpty()) {
            currentTitle = title;
        }
        if (rootView == null || layoutParams == null) return;

        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        int screenWidth = metrics.widthPixels;
        if (audioOnly) {
            mainHandler.removeCallbacks(hideControlsRunnable);
            controlsVisible = false;
            if (controlsOverlay != null) controlsOverlay.setVisibility(View.GONE);
            if (resizeHandle != null) resizeHandle.setVisibility(View.GONE);
            if (playerView != null) {
                playerView.setPlayer(null);
                playerView.setVisibility(View.GONE);
            }
            if (audioTitle != null) {
                audioTitle.setText(currentTitle);
            }
            if (audioBar != null) {
                audioBar.setVisibility(View.VISIBLE);
            }
            int barWidth = clamp(dpToPx(312), dpToPx(220), Math.max(dpToPx(220), screenWidth - dpToPx(16)));
            int barHeight = dpToPx(64);
            layoutParams.width = barWidth;
            layoutParams.height = barHeight;
        } else {
            if (audioBar != null) audioBar.setVisibility(View.GONE);
            if (resizeHandle != null) resizeHandle.setVisibility(View.VISIBLE);
            if (playerView != null) {
                playerView.setVisibility(View.VISIBLE);
                if (attachedPlayer != null) {
                    playerView.setPlayer(attachedPlayer);
                }
            }
            int minWidth = dpToPx(160);
            int maxWidth = (int) (screenWidth * 0.95f);
            savedVideoWidthPx = clamp(savedVideoWidthPx > 0 ? savedVideoWidthPx : prefs.getInt(KEY_WIDTH, (int) (screenWidth * 0.62f)), minWidth, maxWidth);
            layoutParams.width = savedVideoWidthPx;
            layoutParams.height = computeHeight(savedVideoWidthPx);
        }

        layoutParams.x = clamp(layoutParams.x, 0, Math.max(0, screenWidth - layoutParams.width));
        layoutParams.y = clamp(layoutParams.y, 0, Math.max(0, metrics.heightPixels - layoutParams.height));
        if (updateWindow && showing) {
            windowManager.updateViewLayout(rootView, layoutParams);
            if (!audioOnly) {
                setControlsVisible(true);
            }
        }
        updatePlayPauseIcon();
        updateKeepScreenOn();
    }

    public void hide() {
        mainHandler.removeCallbacks(hideControlsRunnable);
        if (attachedPlayer != null) {
            attachedPlayer.removeListener(playerListener);
            attachedPlayer = null;
        }
        if (playerView != null) {
            playerView.setPlayer(null);
        }
        if (showing && rootView != null) {
            try {
                windowManager.removeViewImmediate(rootView);
            } catch (IllegalArgumentException ignored) {
            }
        }
        showing = false;
        controlsVisible = false;
        audioOnlyMode = false;
        rootView = null;
        playerView = null;
        controlsOverlay = null;
        audioBar = null;
        audioTitle = null;
        btnPlayPause = null;
        btnAudioPlayPause = null;
        resizeHandle = null;
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupGestures() {
        GestureDetector tapDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                if (audioOnlyMode) return false;
                setControlsVisible(!controlsVisible);
                return true;
            }

            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                if (audioOnlyMode) return false;
                cycleSizePreset();
                return true;
            }
        });

        ScaleGestureDetector scaleDetector = new ScaleGestureDetector(
                context,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    private int startWidth;

                    @Override
                    public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
                        if (audioOnlyMode) return false;
                        startWidth = layoutParams.width;
                        return true;
                    }

                    @Override
                    public boolean onScale(@NonNull ScaleGestureDetector detector) {
                        if (audioOnlyMode) return false;
                        int targetWidth = Math.round(startWidth * detector.getScaleFactor());
                        applySize(targetWidth);
                        return true;
                    }
                });

        rootView.setOnTouchListener(new View.OnTouchListener() {
            private int initialX;
            private int initialY;
            private float initialTouchX;
            private float initialTouchY;
            private boolean dragging;
            private final int touchSlop = dpToPx(6);

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                scaleDetector.onTouchEvent(event);
                if (scaleDetector.isInProgress()) {
                    dragging = false;
                    return true;
                }
                tapDetector.onTouchEvent(event);

                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        initialX = layoutParams.x;
                        initialY = layoutParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        dragging = false;
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        if (event.getPointerCount() > 1) return true;
                        float dx = event.getRawX() - initialTouchX;
                        float dy = event.getRawY() - initialTouchY;
                        if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            dragging = true;
                        }
                        if (dragging && showing) {
                            DisplayMetrics metrics = context.getResources().getDisplayMetrics();
                            layoutParams.x = clamp(
                                    Math.round(initialX + dx),
                                    0,
                                    Math.max(0, metrics.widthPixels - layoutParams.width));
                            layoutParams.y = clamp(
                                    Math.round(initialY + dy),
                                    0,
                                    Math.max(0, metrics.heightPixels - layoutParams.height));
                            windowManager.updateViewLayout(rootView, layoutParams);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (dragging) {
                            saveGeometry();
                        }
                        dragging = false;
                        return true;
                    }
                    default -> {
                        return false;
                    }
                }
            }
        });
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupResizeHandle() {
        resizeHandle.setOnTouchListener(new View.OnTouchListener() {
            private int startWidth;
            private float startRawX;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (audioOnlyMode) return false;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        startWidth = layoutParams.width;
                        startRawX = event.getRawX();
                        mainHandler.removeCallbacks(hideControlsRunnable);
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        int delta = Math.round(event.getRawX() - startRawX);
                        applySize(startWidth + delta);
                        return true;
                    }
                    case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        saveGeometry();
                        if (controlsVisible) scheduleAutoHide();
                        return true;
                    }
                    default -> {
                        return false;
                    }
                }
            }
        });
    }

    private void cycleSizePreset() {
        if (!showing || audioOnlyMode) return;
        int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
        int small = (int) (screenWidth * 0.46f);
        int medium = (int) (screenWidth * 0.68f);
        int large = (int) (screenWidth * 0.92f);

        int current = layoutParams.width;
        int next;
        if (current < (small + medium) / 2) {
            next = medium;
        } else if (current < (medium + large) / 2) {
            next = large;
        } else {
            next = small;
        }
        applySize(next);
        saveGeometry();
    }

    private void applySize(int requestedWidth) {
        if (!showing || rootView == null || audioOnlyMode) return;
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        int minWidth = dpToPx(160);
        int maxWidth = (int) (metrics.widthPixels * 0.95f);
        int newWidth = clamp(requestedWidth, minWidth, maxWidth);
        int newHeight = computeHeight(newWidth);
        savedVideoWidthPx = newWidth;

        layoutParams.width = newWidth;
        layoutParams.height = newHeight;
        layoutParams.x = clamp(layoutParams.x, 0, Math.max(0, metrics.widthPixels - newWidth));
        layoutParams.y = clamp(layoutParams.y, 0, Math.max(0, metrics.heightPixels - newHeight));
        windowManager.updateViewLayout(rootView, layoutParams);
    }

    private int computeHeight(int widthPx) {
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        int maxHeight = (int) (metrics.heightPixels * 0.72f);
        int minHeight = dpToPx(110);
        int computed = Math.round(widthPx / aspectRatio);
        return clamp(computed, minHeight, maxHeight);
    }

    private void saveGeometry() {
        if (!showing) return;
        SharedPreferences.Editor editor = prefs.edit()
                .putInt(KEY_X, layoutParams.x)
                .putInt(KEY_Y, layoutParams.y);
        if (!audioOnlyMode) {
            savedVideoWidthPx = layoutParams.width;
            editor.putInt(KEY_WIDTH, layoutParams.width);
        }
        editor.apply();
    }

    private void setControlsVisible(boolean visible) {
        controlsVisible = !audioOnlyMode && visible;
        if (controlsOverlay != null) {
            controlsOverlay.setVisibility(controlsVisible ? View.VISIBLE : View.GONE);
        }
        mainHandler.removeCallbacks(hideControlsRunnable);
        if (controlsVisible) {
            scheduleAutoHide();
        }
    }

    private void scheduleAutoHide() {
        mainHandler.removeCallbacks(hideControlsRunnable);
        if (!audioOnlyMode) {
            mainHandler.postDelayed(hideControlsRunnable, AUTO_HIDE_CONTROLS_MS);
        }
    }

    private void updatePlayPauseIcon() {
        if (attachedPlayer == null) return;
        int icon = attachedPlayer.isPlaying()
                ? android.R.drawable.ic_media_pause
                : android.R.drawable.ic_media_play;
        if (btnPlayPause != null) {
            btnPlayPause.setImageResource(icon);
        }
        if (btnAudioPlayPause != null) {
            btnAudioPlayPause.setImageResource(icon);
        }
    }

    private int dpToPx(int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
