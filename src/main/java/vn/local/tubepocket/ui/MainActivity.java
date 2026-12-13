package vn.local.tubepocket.ui;

import android.Manifest;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.lifecycle.Lifecycle;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.tabs.TabLayout;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import vn.local.tubepocket.R;
import vn.local.tubepocket.TubePocketApp;
import vn.local.tubepocket.auth.AuthKeepAliveService;
import vn.local.tubepocket.auth.DeviceOAuthManager;
import vn.local.tubepocket.auth.OAuthStore;
import vn.local.tubepocket.auth.PkceOAuthManager;
import vn.local.tubepocket.auth.YouTubeCookieAuth;
import vn.local.tubepocket.data.PlaylistItem;
import vn.local.tubepocket.data.VideoItem;
import vn.local.tubepocket.extractor.ExtractedVideo;
import vn.local.tubepocket.extractor.YouTubeAccountApi;
import vn.local.tubepocket.extractor.YouTubeRepository;
import vn.local.tubepocket.playback.PlaybackService;

@OptIn(markerClass = UnstableApi.class)
public final class MainActivity extends AppCompatActivity implements PlaybackService.StateListener {
    private static final int TAB_HOME = 0;
    private static final int TAB_PLAYLISTS = 1;
    private static final int TAB_RESULTS = 2;
    private static final int TAB_QUEUE = 3;
    private static final int TAB_HISTORY = 4;
    private static final float[] SPEEDS = {0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
    private static final String PREFS_UI = "tubepocket_ui";
    private static final String KEY_VOICE_LANG = "voice_search_lang";
    private static final String ACTION_PIP_REWIND = "vn.local.tubepocket.PIP_REWIND";
    private static final String ACTION_PIP_PLAY_PAUSE = "vn.local.tubepocket.PIP_PLAY_PAUSE";
    private static final String ACTION_PIP_AUDIO_ONLY = "vn.local.tubepocket.PIP_AUDIO_ONLY";

    private final BroadcastReceiver pipActionReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null) {
                handlePipAction(intent.getAction());
            }
        }
    };

    private View searchBarContainer;
    private EditText searchInput;
    private TextView btnVoiceLang;
    private MaterialButton btnAccount;
    private View clipboardBanner;
    private TextView clipboardLabel;
    private View playerSection;
    private FrameLayout playerFrame;
    private PlayerView mainPlayerView;
    private View playerOverlayTopBar;
    private TextView gestureFeedbackBadge;
    private TextView btnOverlayPrev;
    private TextView btnOverlayNext;
    private TextView btnOverlayCc;
    private TextView btnOverlayQuality;
    private TextView btnOverlaySpeed;
    private TextView btnOverlayLoop;
    private View audioOnlyPlaceholder;
    private MaterialButton btnAudioPlayPause;
    private ProgressBar playerLoading;
    private View playerMetaContainer;
    private TextView videoTitle;
    private TextView videoUploader;
    private TextView modeBadge;
    private TextView videoStats;
    private TextView playerError;
    private MaterialButton btnPrev;
    private MaterialButton btnNext;
    private MaterialButton btnDub;
    private MaterialButton btnCc;
    private MaterialButton btnLoop;
    private MaterialButton btnMiniPlayer;
    private MaterialButton btnAudioOnly;
    private MaterialButton btnQuality;
    private MaterialButton btnSpeed;
    private MaterialButton btnFullscreen;
    private View tabsContainer;
    private TabLayout tabs;
    private TextView btnTitleTranslate;
    private View dividerLine;
    private View playlistHeaderBar;
    private TextView playlistHeaderTitle;
    private View listContainer;
    private RecyclerView videoList;
    private TextView emptyState;
    private ProgressBar listLoading;

    private VideoListAdapter adapter;
    private PlaylistAdapter playlistAdapter;
    private final List<VideoItem> searchResults = new ArrayList<>();
    private final List<VideoItem> homeVideos = new ArrayList<>();
    private final List<PlaylistItem> myPlaylists = new ArrayList<>();
    @Nullable private List<VideoItem> activePlaylistVideos;
    @Nullable private String activePlaylistTitle;
    private String homeSourceLabel = "Home Recommendations";
    private int selectedTab = TAB_RESULTS;
    private int defaultPlayerFrameHeightPx;
    private boolean fullscreen;
    private boolean suppressAutoPip;
    private boolean inPipMode;
    private boolean pipExitPendingStop;
    private boolean resumePlaybackAfterVoiceCancel;
    private boolean hasSearchResults;
    @Nullable private String titleTranslateLangCode;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideGestureBadgeTask = () -> {
        if (gestureFeedbackBadge != null) {
            gestureFeedbackBadge.setVisibility(View.GONE);
        }
    };

    private OAuthStore oAuthStore;
    @Nullable private PlaybackService service;
    private boolean bound;
    @Nullable private String pendingLaunchUrl;
    @Nullable private String pendingShortcutId;
    @Nullable private String pendingPlaylistUrl;
    private boolean pendingMiniPlayerAfterLoad;
    @Nullable private String clipboardUrl;
    @Nullable private String lastDismissedClipboardUrl;
    @Nullable private EditText activeCookieInput;
    @Nullable private PkceOAuthManager activePkceManager;

    private final ActivityResultLauncher<String[]> cookieFileLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null || activeCookieInput == null) return;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) return;
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    byte[] chunk = new byte[4096];
                    int read;
                    int total = 0;
                    while ((read = in.read(chunk)) != -1 && total < 512 * 1024) {
                        buf.write(chunk, 0, read);
                        total += read;
                    }
                    String text = buf.toString(StandardCharsets.UTF_8);
                    activeCookieInput.setText(text);
                    Toast.makeText(this, "Imported cookie file", Toast.LENGTH_SHORT).show();
                } catch (Throwable error) {
                    Toast.makeText(this, "Could not read file: " + error.getMessage(),
                            Toast.LENGTH_LONG).show();
                }
            });

    private final ActivityResultLauncher<Intent> overlaySettingsLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (Settings.canDrawOverlays(this) && service != null && service.getCurrentVideo() != null) {
                    launchFloatingMiniPlayer();
                }
            });

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (!granted) {
                    Toast.makeText(this, "Notification permission helps keep background controls visible.",
                            Toast.LENGTH_SHORT).show();
                }
            });

    private final ActivityResultLauncher<Intent> voiceSearchLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                suppressAutoPip = false;
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    ArrayList<String> matches = result.getData()
                            .getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                    if (matches != null && !matches.isEmpty()) {
                        String spoken = matches.get(0) != null ? matches.get(0).trim() : "";
                        if (!spoken.isEmpty()) {
                            resumePlaybackAfterVoiceCancel = false;
                            searchInput.setText(spoken);
                            searchInput.setSelection(spoken.length());
                            submitSearchOrUrl();
                            return;
                        }
                    }
                }
                if (resumePlaybackAfterVoiceCancel) {
                    resumePlaybackAfterVoiceCancel = false;
                    Player p = getActivePlayer();
                    if (p != null && service != null && service.getCurrentVideo() != null) {
                        p.play();
                    }
                }
            });

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (!(binder instanceof PlaybackService.LocalBinder localBinder)) return;
            service = localBinder.getService();
            bound = true;
            service.addListener(MainActivity.this);
            restoreForegroundVideoIfNeeded();
            if (pendingLaunchUrl != null) {
                String url = pendingLaunchUrl;
                String shortcutId = pendingShortcutId;
                pendingLaunchUrl = null;
                pendingShortcutId = null;
                applyShortcutAndPlay(url, shortcutId);
            }
            refreshUi();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bound = false;
            service = null;
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), true);
        setContentView(R.layout.activity_main);

        oAuthStore = ((TubePocketApp) getApplication()).getOAuthStore();
        bindViews();
        setupInsets();
        setupTabs();
        setupRecycler();
        setupActions();
        setupBackNavigation();
        updateAccountButton();
        updateVoiceLangButton();
        registerPipActionReceiver();

        handleIntent(getIntent(), false);
        if (oAuthStore.isSignedIn()) {
            if (pendingLaunchUrl == null && pendingPlaylistUrl == null) {
                selectedTab = TAB_HOME;
                TabLayout.Tab homeTab = tabs.getTabAt(TAB_HOME);
                if (homeTab != null) homeTab.select();
            }
            loadSignedInAccountAndFeeds();
        }
        if (pendingPlaylistUrl != null) {
            String pl = pendingPlaylistUrl;
            pendingPlaylistUrl = null;
            openPublicPlaylist(pl);
        }
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent, true);
    }

    @Override
    protected void onStart() {
        super.onStart();
        suppressAutoPip = false;
        Intent serviceIntent = new Intent(this, PlaybackService.class);
        startService(serviceIntent);
        bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE);
        if (service != null) {
            restoreForegroundVideoIfNeeded();
            refreshUi();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        pipExitPendingStop = false;
    }

    private void restoreForegroundVideoIfNeeded() {
        if (service == null) return;
        if (service.isFloatingMiniPlayerActive()) {
            service.exitFloatingMiniPlayer(false);
        }
        boolean isAudioShortcut = TubePocketApp.SHORTCUT_AUDIO.equals(pendingShortcutId);
        if (service.isAudioOnly()
                && pendingLaunchUrl == null
                && !isAudioShortcut
                && !isInPictureInPictureMode()) {
            service.setAudioOnlyMode(false);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        PlaybackService activeService = service;
        boolean stopForDismiss = isFinishing() || pipExitPendingStop;
        pipExitPendingStop = false;
        if (!isInPictureInPictureMode()) {
            mainPlayerView.setPlayer(null);
        }
        if (activeService != null) {
            activeService.removeListener(this);
        }
        if (bound) {
            unbindService(connection);
            bound = false;
        }
        service = null;
        if (stopForDismiss) {
            stopPlaybackIfNotBackground(activeService);
        }
    }

    @Nullable
    private Player getActivePlayer() {
        return service != null ? service.getPlayer() : null;
    }

    private void stopPlaybackIfNotBackground(@Nullable PlaybackService target) {
        PlaybackService svc = target != null ? target : PlaybackService.getActiveInstance();
        if (svc != null && !svc.isAudioOnly() && !svc.isFloatingMiniPlayerActive()) {
            svc.pauseAndStopIfIdle();
        }
    }

    @Override
    protected void onDestroy() {
        if (activePkceManager != null) {
            activePkceManager.cancel();
            activePkceManager = null;
        }
        AuthKeepAliveService.stop(this);
        uiHandler.removeCallbacks(hideGestureBadgeTask);
        activeCookieInput = null;
        YouTubeRepository.clearPendingListVotes();
        try {
            unregisterReceiver(pipActionReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        super.onDestroy();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && shouldAutoEnterPip()) {
            enterSystemPip();
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (isInPictureInPictureMode() || service == null
                || service.getCurrentVideo() == null || service.isAudioOnly()) {
            return;
        }
        boolean isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (isLandscape && !fullscreen) {
            applyFullscreenUi(true);
        } else if (!isLandscape && fullscreen) {
            applyFullscreenUi(false);
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, @NonNull Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        boolean wasInPip = inPipMode;
        inPipMode = isInPictureInPictureMode;
        updatePipLayout(isInPictureInPictureMode);
        if (isInPictureInPictureMode) {
            pipExitPendingStop = false;
            return;
        }
        if (wasInPip) {
            if (getLifecycle().getCurrentState() == Lifecycle.State.CREATED) {
                pipExitPendingStop = false;
                stopPlaybackIfNotBackground(service);
                return;
            }
            pipExitPendingStop = true;
        }
        Player p = getActivePlayer();
        if (p != null && service != null && !service.isAudioOnly()) {
            mainPlayerView.setPlayer(p);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !fullscreen && !isInPictureInPictureMode()) {
            checkClipboardForYouTubeUrl();
        }
    }

    @Override
    public void onPlaybackStateUpdated() {
        runOnUiThread(this::refreshUi);
    }

    private void bindViews() {
        searchBarContainer = findViewById(R.id.search_bar_container);
        searchInput = findViewById(R.id.search_input);
        btnVoiceLang = findViewById(R.id.btn_voice_lang);
        btnAccount = findViewById(R.id.btn_account);
        clipboardBanner = findViewById(R.id.clipboard_banner);
        clipboardLabel = findViewById(R.id.clipboard_label);
        playerSection = findViewById(R.id.player_section);
        playerFrame = findViewById(R.id.player_frame);
        mainPlayerView = findViewById(R.id.main_player_view);
        playerOverlayTopBar = findViewById(R.id.player_overlay_top_bar);
        gestureFeedbackBadge = findViewById(R.id.gesture_feedback_badge);
        btnOverlayPrev = findViewById(R.id.btn_overlay_prev);
        btnOverlayNext = findViewById(R.id.btn_overlay_next);
        btnOverlayCc = findViewById(R.id.btn_overlay_cc);
        btnOverlayQuality = findViewById(R.id.btn_overlay_quality);
        btnOverlaySpeed = findViewById(R.id.btn_overlay_speed);
        btnOverlayLoop = findViewById(R.id.btn_overlay_loop);
        audioOnlyPlaceholder = findViewById(R.id.audio_only_placeholder);
        btnAudioPlayPause = findViewById(R.id.btn_audio_play_pause);
        playerLoading = findViewById(R.id.player_loading);
        playerMetaContainer = findViewById(R.id.player_meta_container);
        videoTitle = findViewById(R.id.video_title);
        videoUploader = findViewById(R.id.video_uploader);
        modeBadge = findViewById(R.id.mode_badge);
        videoStats = findViewById(R.id.video_stats);
        playerError = findViewById(R.id.player_error);
        btnPrev = findViewById(R.id.btn_prev);
        btnNext = findViewById(R.id.btn_next);
        btnDub = findViewById(R.id.btn_dub);
        btnCc = findViewById(R.id.btn_cc);
        btnLoop = findViewById(R.id.btn_loop);
        btnMiniPlayer = findViewById(R.id.btn_mini_player);
        btnAudioOnly = findViewById(R.id.btn_audio_only);
        btnQuality = findViewById(R.id.btn_quality);
        btnSpeed = findViewById(R.id.btn_speed);
        btnFullscreen = findViewById(R.id.btn_fullscreen);
        tabsContainer = findViewById(R.id.tabs_container);
        tabs = findViewById(R.id.tabs);
        btnTitleTranslate = findViewById(R.id.btn_title_translate);
        dividerLine = findViewById(R.id.divider_line);
        playlistHeaderBar = findViewById(R.id.playlist_header_bar);
        playlistHeaderTitle = findViewById(R.id.playlist_header_title);
        listContainer = findViewById(R.id.list_container);
        videoList = findViewById(R.id.video_list);
        emptyState = findViewById(R.id.empty_state);
        listLoading = findViewById(R.id.list_loading);

        defaultPlayerFrameHeightPx = playerFrame.getLayoutParams().height;
    }

    private void setupInsets() {
        View root = findViewById(R.id.main_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, windowInsets) -> {
            if (fullscreen || isInPictureInPictureMode()) {
                view.setPadding(0, 0, 0, 0);
                return WindowInsetsCompat.CONSUMED;
            }
            Insets bars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return windowInsets;
        });
    }

    private void setupTabs() {
        tabs.addTab(tabs.newTab().setText("Home"));
        tabs.addTab(tabs.newTab().setText("Playlists"));
        tabs.addTab(tabs.newTab().setText("Up Next"));
        tabs.addTab(tabs.newTab().setText("Queue"));
        tabs.addTab(tabs.newTab().setText("History"));
        TabLayout.Tab defaultTab = tabs.getTabAt(selectedTab);
        if (defaultTab != null) defaultTab.select();
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                selectedTab = tab.getPosition();
                refreshList();
            }

            @Override public void onTabUnselected(TabLayout.Tab tab) {}
            @Override public void onTabReselected(TabLayout.Tab tab) { refreshList(); }
        });
    }

    private void setupRecycler() {
        adapter = new VideoListAdapter(new VideoListAdapter.Listener() {
            @Override
            public void onItemClick(@NonNull VideoItem item) {
                playUrl(item.url);
            }

            @Override
            public void onActionClick(@NonNull VideoItem item) {
                if (service == null) return;
                if (selectedTab == TAB_QUEUE) {
                    service.removeFromQueue(item);
                } else {
                    service.enqueue(item);
                    Toast.makeText(MainActivity.this, "Added to queue", Toast.LENGTH_SHORT).show();
                }
                refreshList();
            }
        });
        playlistAdapter = new PlaylistAdapter(this::openAccountPlaylist);
        videoList.setLayoutManager(new LinearLayoutManager(this));
        videoList.setAdapter(adapter);
    }

    private void setupActions() {
        btnAccount.setOnClickListener(v -> showAccountDialog());
        View voiceBtn = findViewById(R.id.btn_voice_search);
        voiceBtn.setOnClickListener(v -> startVoiceSearch());
        voiceBtn.setOnLongClickListener(v -> {
            showVoiceLanguageDialog(true);
            return true;
        });
        btnVoiceLang.setOnClickListener(v -> showVoiceLanguageDialog(false));
        findViewById(R.id.btn_search).setOnClickListener(v -> submitSearchOrUrl());
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getAction() == KeyEvent.ACTION_DOWN
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO || enter) {
                submitSearchOrUrl();
                return true;
            }
            return false;
        });

        btnPrev.setOnClickListener(v -> {
            if (service != null) service.skipToPrevious();
        });
        btnNext.setOnClickListener(v -> {
            if (service != null) service.skipToNext();
        });
        btnDub.setOnClickListener(v -> showDubDialog());
        btnCc.setOnClickListener(v -> showSubtitleDialog());
        btnTitleTranslate.setOnClickListener(v -> showTitleTranslationDialog());
        btnLoop.setOnClickListener(v -> {
            if (service != null) service.setRepeatOne(!service.isRepeatOne());
        });

        btnOverlayPrev.setOnClickListener(v -> {
            if (service != null) service.skipToPrevious();
        });
        btnOverlayNext.setOnClickListener(v -> {
            if (service != null) service.skipToNext();
        });
        btnOverlayCc.setOnClickListener(v -> showSubtitleDialog());
        btnOverlayQuality.setOnClickListener(v -> showQualityMenu(v));
        btnOverlaySpeed.setOnClickListener(v -> showSpeedMenu(v));
        btnOverlayLoop.setOnClickListener(v -> {
            if (service != null) service.setRepeatOne(!service.isRepeatOne());
        });

        btnMiniPlayer.setOnClickListener(v -> onMiniPlayerClicked());
        btnAudioOnly.setOnClickListener(v -> toggleAudioOnly());
        btnQuality.setOnClickListener(v -> showQualityMenu(v));
        btnSpeed.setOnClickListener(v -> showSpeedMenu(v));
        btnFullscreen.setOnClickListener(v -> setFullscreen(!fullscreen));
        videoStats.setOnClickListener(v -> showExactVideoStatsToast());

        mainPlayerView.setFullscreenButtonClickListener(isFull -> setFullscreen(isFull));
        mainPlayerView.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener) visibility -> {
            boolean show = (visibility == View.VISIBLE)
                    && service != null && !service.isAudioOnly() && !isInPictureInPictureMode();
            playerOverlayTopBar.setVisibility(show ? View.VISIBLE : View.GONE);
        });
        setupPlayerGestures();

        btnAudioPlayPause.setOnClickListener(v -> {
            Player p = getActivePlayer();
            if (p == null) return;
            if (p.isPlaying()) p.pause();
            else p.play();
        });
        findViewById(R.id.btn_minimize_app).setOnClickListener(v -> {
            suppressAutoPip = true;
            moveTaskToBack(true);
        });

        findViewById(R.id.btn_clipboard_play).setOnClickListener(v -> {
            if (clipboardUrl == null) return;
            String url = clipboardUrl;
            dismissClipboardBanner(url);
            applyShortcutAndPlay(url, TubePocketApp.SHORTCUT_PLAY);
        });
        findViewById(R.id.btn_clipboard_audio).setOnClickListener(v -> {
            if (clipboardUrl == null) return;
            String url = clipboardUrl;
            dismissClipboardBanner(url);
            applyShortcutAndPlay(url, TubePocketApp.SHORTCUT_AUDIO);
        });
        findViewById(R.id.btn_clipboard_dismiss).setOnClickListener(v ->
                dismissClipboardBanner(clipboardUrl));

        findViewById(R.id.btn_playlist_back).setOnClickListener(v -> {
            activePlaylistVideos = null;
            activePlaylistTitle = null;
            refreshList();
        });
        findViewById(R.id.btn_playlist_play_all).setOnClickListener(v -> {
            if (service == null || activePlaylistVideos == null || activePlaylistVideos.isEmpty()) return;
            service.playPlaylist(activePlaylistVideos);
            TabLayout.Tab upNext = tabs.getTabAt(TAB_RESULTS);
            if (upNext != null) upNext.select();
        });
    }

    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (fullscreen) {
                    setFullscreen(false);
                    return;
                }
                if (service != null && !service.isAudioOnly() && !service.isFloatingMiniPlayerActive()) {
                    service.pauseAndStopIfIdle();
                }
                finish();
            }
        });
    }

    private void startVoiceSearch() {
        hideKeyboard();
        String savedTag = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                .getString(KEY_VOICE_LANG, "");
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        if (!savedTag.isEmpty()) {
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, savedTag);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, savedTag);
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT,
                    "Speak (" + formatLanguageLabel(savedTag) + ") — hold mic to change");
        } else {
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT,
                    "Speak to search — hold mic to change language");
        }

        Player voicePlayer = getActivePlayer();
        boolean wasPlaying = voicePlayer != null && voicePlayer.isPlaying();
        if (wasPlaying) {
            voicePlayer.pause();
            resumePlaybackAfterVoiceCancel = true;
        } else {
            resumePlaybackAfterVoiceCancel = false;
        }
        suppressAutoPip = true;
        try {
            voiceSearchLauncher.launch(intent);
        } catch (ActivityNotFoundException e) {
            suppressAutoPip = false;
            if (resumePlaybackAfterVoiceCancel) {
                resumePlaybackAfterVoiceCancel = false;
                Player resumePlayer = getActivePlayer();
                if (resumePlayer != null) resumePlayer.play();
            }
            Toast.makeText(this, "Voice search is not available on this device.", Toast.LENGTH_LONG).show();
        }
    }

    private void showVoiceLanguageDialog(boolean startListeningAfterPick) {
        List<String[]> allLanguages = buildAllVoiceLanguages();
        String currentTag = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                .getString(KEY_VOICE_LANG, "");
        showSearchableLanguagePicker(
                "Voice Search Language",
                "Filter language (e.g. Vietnamese, Japanese, Auto)…",
                allLanguages,
                currentTag,
                (code, label) -> {
                    getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                            .edit()
                            .putString(KEY_VOICE_LANG, code)
                            .apply();
                    updateVoiceLangButton();
                    Toast.makeText(this, "Voice language: " + label, Toast.LENGTH_SHORT).show();
                    if (startListeningAfterPick) {
                        startVoiceSearch();
                    }
                });
    }

    private interface LanguagePickCallback {
        void onPicked(@NonNull String code, @NonNull String label);
    }

    private void showSearchableLanguagePicker(
            @NonNull String title,
            @NonNull String filterHint,
            @NonNull List<String[]> entries,
            @NonNull String currentCode,
            @NonNull LanguagePickCallback callback) {
        float density = getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * density);
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, pad / 2);

        EditText filterInput = new EditText(this);
        filterInput.setHint(filterHint);
        filterInput.setSingleLine(true);
        filterInput.setInputType(InputType.TYPE_CLASS_TEXT);
        container.addView(filterInput);

        ListView listView = new ListView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.round(360 * density));
        lp.topMargin = Math.round(8 * density);
        listView.setLayoutParams(lp);
        container.addView(listView);

        List<String[]> filtered = new ArrayList<>();
        List<String> displayRows = new ArrayList<>();
        ArrayAdapter<String> listAdapter = new ArrayAdapter<>(
                this,
                android.R.layout.simple_list_item_1,
                displayRows);
        listView.setAdapter(listAdapter);

        Runnable applyFilter = () -> {
            String q = filterInput.getText().toString().trim().toLowerCase(Locale.ROOT);
            filtered.clear();
            displayRows.clear();
            for (String[] entry : entries) {
                if (q.isEmpty()
                        || entry[1].toLowerCase(Locale.ROOT).contains(q)
                        || entry[0].toLowerCase(Locale.ROOT).contains(q)) {
                    filtered.add(entry);
                    String rowText = (!currentCode.isEmpty() && entry[0].equalsIgnoreCase(currentCode))
                            || (currentCode.isEmpty() && entry[0].isEmpty())
                            ? entry[1] + " ✓"
                            : entry[1];
                    displayRows.add(rowText);
                }
            }
            listAdapter.notifyDataSetChanged();
        };
        applyFilter.run();

        filterInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                applyFilter.run();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(container)
                .setNegativeButton("Cancel", null)
                .create();

        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= filtered.size()) return;
            String[] chosen = filtered.get(position);
            dialog.dismiss();
            callback.onPicked(chosen[0], chosen[1]);
        });

        dialog.show();
    }

    private void updateVoiceLangButton() {
        if (btnVoiceLang == null) return;
        String savedTag = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                .getString(KEY_VOICE_LANG, "");
        if (savedTag.isEmpty()) {
            btnVoiceLang.setText("Auto ▾");
            return;
        }
        String lang = Locale.forLanguageTag(savedTag).getLanguage();
        String code = (lang != null && !lang.isEmpty())
                ? lang.toUpperCase(Locale.ROOT)
                : savedTag.toUpperCase(Locale.ROOT);
        btnVoiceLang.setText(code + " ▾");
    }

    @NonNull
    private static List<String[]> buildAllVoiceLanguages() {
        Map<String, String> ordered = new LinkedHashMap<>();
        ordered.put("", "Auto (Device & Google Voice languages)");

        String[] pinned = {
                Locale.getDefault().toLanguageTag(),
                "vi-VN", "en-US", "zh-CN", "ja-JP", "ko-KR",
                "es-ES", "fr-FR", "de-DE", "th-TH", "id-ID",
                "pt-BR", "ru-RU", "ar-SA", "hi-IN"
        };
        for (String tag : pinned) {
            Locale loc = Locale.forLanguageTag(tag);
            if (!loc.getLanguage().isEmpty() && !loc.getCountry().isEmpty()) {
                ordered.putIfAbsent(loc.toLanguageTag(), formatLocaleChoice(loc));
            }
        }

        List<Locale> rest = new ArrayList<>();
        for (Locale loc : Locale.getAvailableLocales()) {
            if (!loc.getLanguage().isEmpty() && !loc.getCountry().isEmpty()) {
                String tag = loc.toLanguageTag();
                if (!ordered.containsKey(tag)) {
                    rest.add(loc);
                }
            }
        }
        rest.sort(Comparator.comparing(l -> l.getDisplayName(Locale.getDefault()),
                String.CASE_INSENSITIVE_ORDER));
        for (Locale loc : rest) {
            ordered.putIfAbsent(loc.toLanguageTag(), formatLocaleChoice(loc));
        }

        List<String[]> result = new ArrayList<>(ordered.size());
        for (Map.Entry<String, String> entry : ordered.entrySet()) {
            result.add(new String[]{entry.getKey(), entry.getValue()});
        }
        return result;
    }

    @NonNull
    private static String formatLocaleChoice(@NonNull Locale loc) {
        String sysName = loc.getDisplayName(Locale.getDefault());
        String nativeName = loc.getDisplayName(loc);
        String tag = loc.toLanguageTag();
        if (!nativeName.isEmpty() && !nativeName.equalsIgnoreCase(sysName)) {
            return sysName + " — " + nativeName + " [" + tag + "]";
        }
        return sysName + " [" + tag + "]";
    }

    @NonNull
    private static String formatLanguageLabel(@NonNull String tag) {
        Locale loc = Locale.forLanguageTag(tag);
        String name = loc.getDisplayName(Locale.getDefault());
        return !name.isEmpty() ? name : tag;
    }

    private void submitSearchOrUrl() {
        String text = searchInput.getText().toString().trim();
        if (text.isEmpty()) return;
        hideKeyboard();

        String playlistUrl = YouTubeRepository.extractPlaylistUrl(text);
        if (playlistUrl != null) {
            openPublicPlaylist(playlistUrl);
            return;
        }

        String ytUrl = YouTubeRepository.extractYouTubeUrl(text);
        if (ytUrl != null) {
            playUrl(ytUrl);
            return;
        }

        hasSearchResults = true;
        TabLayout.Tab resultsTab = tabs.getTabAt(TAB_RESULTS);
        if (resultsTab != null) {
            resultsTab.setText("Search");
            resultsTab.select();
        }
        selectedTab = TAB_RESULTS;
        listLoading.setVisibility(View.VISIBLE);
        emptyState.setVisibility(View.GONE);

        YouTubeRepository.search(text, new YouTubeRepository.Callback<>() {
            @Override
            public void onSuccess(@NonNull List<VideoItem> result) {
                listLoading.setVisibility(View.GONE);
                searchResults.clear();
                searchResults.addAll(result);
                refreshList();
            }

            @Override
            public void onError(@NonNull Throwable error) {
                listLoading.setVisibility(View.GONE);
                Toast.makeText(MainActivity.this,
                        "Search failed: " + error.getMessage(), Toast.LENGTH_LONG).show();
                refreshList();
            }
        });
    }

    private void playUrl(@NonNull String url) {
        if (url.isEmpty()) return;
        hasSearchResults = false;
        TabLayout.Tab firstTab = tabs.getTabAt(TAB_RESULTS);
        if (firstTab != null) {
            firstTab.setText("Up Next");
        }
        if (service != null) {
            service.loadAndPlay(url);
        } else {
            pendingLaunchUrl = url;
        }
    }

    private void onMiniPlayerClicked() {
        if (service == null || service.getCurrentVideo() == null) return;
        if (Settings.canDrawOverlays(this)) {
            launchFloatingMiniPlayer();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Resizable Floating Mini-Player")
                .setMessage("Allow \"Display over other apps\" to freely drag and resize the mini-player anywhere, or use Android System PiP.")
                .setPositiveButton("Enable Floating Player", (d, w) -> {
                    Intent intent = new Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                    overlaySettingsLauncher.launch(intent);
                })
                .setNegativeButton("Use System PiP", (d, w) -> enterSystemPip())
                .show();
    }

    private void launchFloatingMiniPlayer() {
        if (service == null) return;
        suppressAutoPip = true;
        updatePipParams();
        mainPlayerView.setPlayer(null);
        if (service.enterFloatingMiniPlayer()) {
            moveTaskToBack(true);
        }
    }

    private void toggleAudioOnly() {
        if (service == null) return;
        boolean next = !service.isAudioOnly();
        if (next && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
        service.setAudioOnlyMode(next);
        refreshUi();
    }

    @NonNull
    private String formatVideoStats(@NonNull ExtractedVideo video) {
        List<String> parts = new ArrayList<>(3);
        if (video.uploadDateTimeText != null && !video.uploadDateTimeText.isEmpty()) {
            parts.add(video.uploadDateTimeText);
        }
        parts.add("👍 " + ExtractedVideo.formatCompactCount(video.getLikeCount()));
        long dislikes = video.getDislikeCount();
        String dislikeText = dislikes >= 0
                ? ExtractedVideo.formatCompactCount(dislikes)
                : (video.isVotesLoaded() ? "—" : "…");
        parts.add("👎 " + dislikeText);
        return String.join("  •  ", parts);
    }

    private void showExactVideoStatsToast() {
        if (service == null) return;
        ExtractedVideo video = service.getCurrentVideo();
        if (video == null) return;
        String datePart = video.uploadDateTimeText != null && !video.uploadDateTimeText.isEmpty()
                ? video.uploadDateTimeText + " | "
                : "";
        String likes = video.getLikeCount() >= 0
                ? String.format(Locale.US, "%,d", video.getLikeCount())
                : "—";
        String dislikes = video.getDislikeCount() >= 0
                ? String.format(Locale.US, "%,d", video.getDislikeCount())
                : (video.isVotesLoaded() ? "—" : "Loading…");
        Toast.makeText(
                this,
                datePart + "Likes: " + likes + " | Dislikes: " + dislikes,
                Toast.LENGTH_LONG
        ).show();
    }

    private void showDubDialog() {
        if (service == null || service.getCurrentVideo() == null) return;
        List<ExtractedVideo.AudioTrackOption> tracks = service.getCurrentVideo().audioTracks;
        if (tracks.size() <= 1) {
            Toast.makeText(this, "Only original audio track is available for this video.", Toast.LENGTH_SHORT).show();
            return;
        }
        int activeIdx = service.getCurrentAudioTrackIndex();
        String[] labels = new String[tracks.size()];
        for (int i = 0; i < tracks.size(); i++) {
            ExtractedVideo.AudioTrackOption track = tracks.get(i);
            labels[i] = i == activeIdx ? track.label + " ✓" : track.label;
        }
        new AlertDialog.Builder(this)
                .setTitle("Audio / Dub Track")
                .setItems(labels, (d, which) -> {
                    if (service != null) {
                        service.setAudioTrackIndex(which);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showTitleTranslationDialog() {
        final String[] codes = {null, "en", "vi", "ja", "ko", "zh-CN", "es", "fr", "__other__"};
        String[] labels = {
                titleTranslateLangCode == null ? "Off (Original titles) ✓" : "Off (Original titles)",
                formatTitleLangMenuOption("English (en)", "en"),
                formatTitleLangMenuOption("Vietnamese (vi)", "vi"),
                formatTitleLangMenuOption("Japanese (ja)", "ja"),
                formatTitleLangMenuOption("Korean (ko)", "ko"),
                formatTitleLangMenuOption("Chinese (zh-CN)", "zh-CN"),
                formatTitleLangMenuOption("Spanish (es)", "es"),
                formatTitleLangMenuOption("French (fr)", "fr"),
                "Other language…"
        };
        new AlertDialog.Builder(this)
                .setTitle("Title Translation")
                .setItems(labels, (d, which) -> {
                    if (which < 0 || which >= codes.length) return;
                    String chosen = codes[which];
                    if ("__other__".equals(chosen)) {
                        showTitleTranslateOtherLanguageDialog();
                    } else {
                        applyTitleTranslationLang(chosen);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @NonNull
    private String formatTitleLangMenuOption(@NonNull String base, @NonNull String code) {
        return code.equalsIgnoreCase(titleTranslateLangCode) ? base + " ✓" : base;
    }

    private void showTitleTranslateOtherLanguageDialog() {
        showSearchableLanguagePicker(
                "Translate Titles To",
                "Filter target language (e.g. English, Vietnamese, German)…",
                buildAllTranslateLanguages(),
                titleTranslateLangCode != null ? titleTranslateLangCode : "",
                (code, label) -> applyTitleTranslationLang(code));
    }

    private void applyTitleTranslationLang(@Nullable String langCode) {
        String normalized = (langCode != null && !langCode.trim().isEmpty())
                ? langCode.trim() : null;
        this.titleTranslateLangCode = normalized;
        if (normalized == null) {
            YouTubeRepository.clearPendingTitleTranslations();
        }
        adapter.setTitleTranslationLang(normalized);
        refreshTitleTranslateButton();
        refreshUi();
        Toast.makeText(
                this,
                normalized == null
                        ? "Title translation: Off"
                        : "Title translation: " + normalized.toUpperCase(Locale.ROOT),
                Toast.LENGTH_SHORT
        ).show();
    }

    private void refreshTitleTranslateButton() {
        if (btnTitleTranslate == null) return;
        if (titleTranslateLangCode == null) {
            btnTitleTranslate.setText("Title: OFF");
            btnTitleTranslate.setTextColor(ContextCompat.getColor(this, R.color.tp_text_secondary));
        } else {
            btnTitleTranslate.setText("Title: " + titleTranslateLangCode.toUpperCase(Locale.ROOT));
            btnTitleTranslate.setTextColor(0xFFFF5252);
        }
    }

    private void showQualityMenu(@NonNull View anchor) {
        if (service == null || service.getCurrentVideo() == null) return;
        List<ExtractedVideo.QualityOption> options = service.getCurrentVideo().videoQualities;
        if (options.isEmpty()) {
            Toast.makeText(this, "No alternate video qualities available.", Toast.LENGTH_SHORT).show();
            return;
        }
        PopupMenu menu = new PopupMenu(this, anchor);
        for (int i = 0; i < options.size(); i++) {
            ExtractedVideo.QualityOption opt = options.get(i);
            String title = (!service.isAudioOnly() && i == service.getCurrentQualityIndex())
                    ? opt.label + " ✓"
                    : opt.label;
            menu.getMenu().add(0, i, i, title);
        }
        String savedLabel = service.getPreferredQualityLabel();
        if (savedLabel != null) {
            menu.getMenu().add(0, -1, options.size(), "Reset to Auto (saved: " + savedLabel + ")");
        }
        menu.setOnMenuItemClickListener(item -> {
            if (service == null) return true;
            int id = item.getItemId();
            if (id == -1) {
                service.resetPreferredQuality();
                Toast.makeText(this, "Quality preference reset to Auto", Toast.LENGTH_SHORT).show();
            } else if (id >= 0 && id < options.size()) {
                ExtractedVideo.QualityOption opt = options.get(id);
                service.setQualityIndex(id);
                if (!opt.isHls && opt.height > 0) {
                    Toast.makeText(this, "Saved preferred quality: " + opt.label, Toast.LENGTH_SHORT).show();
                }
            }
            return true;
        });
        menu.show();
    }

    private void showSpeedMenu(@NonNull View anchor) {
        if (service == null) return;
        PopupMenu menu = new PopupMenu(this, anchor);
        for (int i = 0; i < SPEEDS.length; i++) {
            float s = SPEEDS[i];
            String label = s + "x";
            if (Math.abs(s - service.getPlaybackSpeed()) < 0.01f) label += " ✓";
            menu.getMenu().add(0, i, i, label);
        }
        menu.setOnMenuItemClickListener(item -> {
            if (service != null) {
                service.setPlaybackSpeed(SPEEDS[item.getItemId()]);
            }
            return true;
        });
        menu.show();
    }

    private void showSubtitleDialog() {
        if (service == null || service.getCurrentVideo() == null) return;
        ExtractedVideo video = service.getCurrentVideo();
        if (video.subtitles.isEmpty()) {
            Toast.makeText(this, "No captions available for this video.", Toast.LENGTH_SHORT).show();
            return;
        }

        ExtractedVideo.SubtitleOption bestBase = video.pickBestCaptionSource();
        boolean ccOn = service.isSubtitlesEnabled();
        String activeLabel = service.getActiveSubtitleLabel();

        List<String> labels = new ArrayList<>();
        labels.add(ccOn ? "Off" : "Off ✓");
        for (ExtractedVideo.SubtitleOption opt : video.subtitles) {
            boolean selected = ccOn && opt.label.equals(activeLabel);
            labels.add(selected ? opt.label + " ✓" : opt.label);
        }
        int translateIdx = -1;
        if (bestBase != null) {
            translateIdx = labels.size();
            labels.add("Auto-Translate to any language…");
        }
        final int finalTranslateIdx = translateIdx;

        new AlertDialog.Builder(this)
                .setTitle("Captions / Subtitles")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (service == null) return;
                    if (which == 0) {
                        service.setSubtitleTrack(null, null, null, false, "");
                    } else if (which == finalTranslateIdx && bestBase != null) {
                        showTranslateLanguageDialog(bestBase);
                    } else {
                        int trackIdx = which - 1;
                        if (trackIdx >= 0 && trackIdx < video.subtitles.size()) {
                            ExtractedVideo.SubtitleOption chosen = video.subtitles.get(trackIdx);
                            service.setSubtitleTrack(
                                    chosen.buildVttUrl(null),
                                    chosen.label,
                                    chosen.languageTag,
                                    true,
                                    chosen.languageTag);
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showTranslateLanguageDialog(@NonNull ExtractedVideo.SubtitleOption baseTrack) {
        String currentCode = getSharedPreferences(PlaybackService.PREFS_UI, MODE_PRIVATE)
                .getString(PlaybackService.KEY_CC_LANG, "");
        showSearchableLanguagePicker(
                "Auto-Translate Captions",
                "Filter target language (e.g. Vietnamese, English, Japanese)…",
                buildAllTranslateLanguages(),
                currentCode,
                (tlang, label) -> {
                    if (service == null) return;
                    String display = "Translated: " + formatLanguageLabel(tlang);
                    service.setSubtitleTrack(
                            baseTrack.buildVttUrl(tlang),
                            display,
                            tlang,
                            true,
                            tlang);
                    Toast.makeText(this, "Captions: " + label, Toast.LENGTH_SHORT).show();
                });
    }

    @NonNull
    private static List<String[]> buildAllTranslateLanguages() {
        Map<String, String> ordered = new LinkedHashMap<>();
        String[] pinned = {
                toYouTubeTranslateCode(Locale.getDefault()),
                "vi", "en", "zh-Hans", "zh-Hant", "ja", "ko",
                "es", "fr", "de", "th", "id", "pt", "ru", "ar", "hi"
        };
        for (String code : pinned) {
            if (code == null || code.isEmpty()) continue;
            Locale loc = Locale.forLanguageTag(code);
            ordered.putIfAbsent(code, formatLanguageChoice(code, loc));
        }

        List<Locale> rest = new ArrayList<>();
        for (Locale loc : Locale.getAvailableLocales()) {
            String lang = loc.getLanguage();
            if (lang == null || lang.isEmpty()) continue;
            String code = toYouTubeTranslateCode(loc);
            if (!ordered.containsKey(code)) {
                rest.add(loc);
            }
        }
        rest.sort(Comparator.comparing(l -> l.getDisplayName(Locale.getDefault()),
                String.CASE_INSENSITIVE_ORDER));
        for (Locale loc : rest) {
            String code = toYouTubeTranslateCode(loc);
            ordered.putIfAbsent(code, formatLanguageChoice(code, loc));
        }

        List<String[]> result = new ArrayList<>(ordered.size());
        for (Map.Entry<String, String> entry : ordered.entrySet()) {
            result.add(new String[]{entry.getKey(), entry.getValue()});
        }
        return result;
    }

    @NonNull
    private static String formatLanguageChoice(@NonNull String code, @NonNull Locale loc) {
        String sysName = loc.getDisplayLanguage(Locale.getDefault());
        String nativeName = loc.getDisplayLanguage(loc);
        if (sysName.isEmpty()) sysName = code;
        if (!nativeName.isEmpty() && !nativeName.equalsIgnoreCase(sysName)) {
            return sysName + " — " + nativeName + " [" + code + "]";
        }
        return sysName + " [" + code + "]";
    }

    @NonNull
    private static String toYouTubeTranslateCode(@NonNull Locale loc) {
        String lang = loc.getLanguage();
        if ("zh".equals(lang)) {
            String country = loc.getCountry();
            if ("TW".equalsIgnoreCase(country) || "HK".equalsIgnoreCase(country)
                    || "Hant".equalsIgnoreCase(loc.getScript())) {
                return "zh-Hant";
            }
            return "zh-Hans";
        }
        return lang != null ? lang : "en";
    }

    private void showGestureBadge(@NonNull String text, boolean autoHide) {
        uiHandler.removeCallbacks(hideGestureBadgeTask);
        gestureFeedbackBadge.setText(text);
        gestureFeedbackBadge.setVisibility(View.VISIBLE);
        if (autoHide) {
            uiHandler.postDelayed(hideGestureBadgeTask, 950L);
        }
    }

    private void hideGestureBadgeNow() {
        uiHandler.removeCallbacks(hideGestureBadgeTask);
        if (gestureFeedbackBadge != null) {
            gestureFeedbackBadge.setVisibility(View.GONE);
        }
    }

    private void setupPlayerGestures() {
        final AudioManager audioManager = getSystemService(AudioManager.class);
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        final int MODE_NONE = 0;
        final int MODE_BRIGHTNESS = 1;
        final int MODE_VOLUME = 2;

        final int[] dragMode = {MODE_NONE};
        final float[] downX = {0f};
        final float[] downY = {0f};
        final float[] startBrightness = {0.5f};
        final int[] startVolume = {0};
        final int[] maxVolume = {audioManager != null ? audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) : 15};
        final boolean[] holdingFastForward = {false};
        final boolean[] scalingActive = {false};
        final long[] lastSeekTapTimeMs = {0L};
        final int[] seekDirection = {0};
        final int[] seekAccumSec = {0};

        ScaleGestureDetector scaleDetector = new ScaleGestureDetector(
                this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
                        scalingActive[0] = true;
                        return fullscreen;
                    }

                    @Override
                    public boolean onScale(@NonNull ScaleGestureDetector detector) {
                        if (!fullscreen) return false;
                        float factor = detector.getScaleFactor();
                        if (factor > 1.08f) {
                            mainPlayerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
                            showGestureBadge("Zoomed to fill", true);
                            return true;
                        } else if (factor < 0.92f) {
                            mainPlayerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
                            showGestureBadge("Original fit", true);
                            return true;
                        }
                        return false;
                    }

                    @Override
                    public void onScaleEnd(@NonNull ScaleGestureDetector detector) {
                        scalingActive[0] = false;
                    }
                });

        GestureDetector gestureDetector = new GestureDetector(
                this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                        if (mainPlayerView.isControllerFullyVisible()) {
                            mainPlayerView.hideController();
                        } else {
                            mainPlayerView.showController();
                        }
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(@NonNull MotionEvent e) {
                        Player p = getActivePlayer();
                        if (p == null || service == null || service.getCurrentVideo() == null) return false;
                        int w = mainPlayerView.getWidth();
                        if (w <= 0) return false;
                        float ratioX = e.getX() / (float) w;
                        long now = System.currentTimeMillis();

                        if (ratioX < 0.35f) {
                            if (seekDirection[0] == -1 && now - lastSeekTapTimeMs[0] < 850L) {
                                seekAccumSec[0] += 10;
                            } else {
                                seekDirection[0] = -1;
                                seekAccumSec[0] = 10;
                            }
                            lastSeekTapTimeMs[0] = now;
                            p.seekTo(Math.max(0L, p.getCurrentPosition() - 10_000L));
                            showGestureBadge("-" + seekAccumSec[0] + "s ⏪", true);
                            return true;
                        } else if (ratioX > 0.65f) {
                            if (seekDirection[0] == 1 && now - lastSeekTapTimeMs[0] < 850L) {
                                seekAccumSec[0] += 10;
                            } else {
                                seekDirection[0] = 1;
                                seekAccumSec[0] = 10;
                            }
                            lastSeekTapTimeMs[0] = now;
                            long dur = p.getDuration();
                            long target = p.getCurrentPosition() + 10_000L;
                            if (dur > 0L) target = Math.min(dur, target);
                            p.seekTo(target);
                            showGestureBadge("+" + seekAccumSec[0] + "s ⏩", true);
                            return true;
                        } else {
                            if (p.isPlaying()) p.pause();
                            else p.play();
                            return true;
                        }
                    }

                    @Override
                    public void onLongPress(@NonNull MotionEvent e) {
                        if (dragMode[0] != MODE_NONE || scalingActive[0]) return;
                        Player p = getActivePlayer();
                        if (p == null || !p.isPlaying()) return;
                        holdingFastForward[0] = true;
                        service.setTemporaryFastForward(true);
                        showGestureBadge("2× Speed ▶▶", false);
                    }
                });

        mainPlayerView.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX[0] = event.getX();
                downY[0] = event.getY();
                dragMode[0] = MODE_NONE;
                if (mainPlayerView.isControllerFullyVisible()
                        && v.getHeight() > 0 && event.getY() > v.getHeight() * 0.72f) {
                    return false;
                }
            }

            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (holdingFastForward[0]) {
                    holdingFastForward[0] = false;
                    if (service != null) {
                        service.setTemporaryFastForward(false);
                    }
                    hideGestureBadgeNow();
                    return true;
                }
                if (dragMode[0] != MODE_NONE) {
                    dragMode[0] = MODE_NONE;
                    return true;
                }
            }

            scaleDetector.onTouchEvent(event);
            gestureDetector.onTouchEvent(event);

            if (action == MotionEvent.ACTION_MOVE && !holdingFastForward[0]
                    && !scalingActive[0] && event.getPointerCount() == 1) {
                float dx = event.getX() - downX[0];
                float dy = event.getY() - downY[0];
                if (dragMode[0] == MODE_NONE
                        && Math.abs(dy) > touchSlop
                        && Math.abs(dy) > Math.abs(dx) * 1.4f
                        && !(mainPlayerView.isControllerFullyVisible()
                                && v.getHeight() > 0 && downY[0] > v.getHeight() * 0.72f)) {
                    boolean leftSide = downX[0] < (v.getWidth() * 0.5f);
                    if (leftSide) {
                        dragMode[0] = MODE_BRIGHTNESS;
                        WindowManager.LayoutParams wlp = getWindow().getAttributes();
                        startBrightness[0] = wlp.screenBrightness >= 0f ? wlp.screenBrightness : 0.5f;
                    } else if (audioManager != null) {
                        dragMode[0] = MODE_VOLUME;
                        maxVolume[0] = Math.max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                        startVolume[0] = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
                    }
                }

                if (dragMode[0] == MODE_BRIGHTNESS && v.getHeight() > 0) {
                    float delta = -dy / (v.getHeight() * 0.8f);
                    float next = Math.max(0.05f, Math.min(1.0f, startBrightness[0] + delta));
                    WindowManager.LayoutParams wlp = getWindow().getAttributes();
                    wlp.screenBrightness = next;
                    getWindow().setAttributes(wlp);
                    showGestureBadge("Brightness " + Math.round(next * 100f) + "%", true);
                    return true;
                } else if (dragMode[0] == MODE_VOLUME && audioManager != null && v.getHeight() > 0) {
                    float delta = -dy / (v.getHeight() * 0.8f);
                    int nextVol = Math.max(0, Math.min(maxVolume[0],
                            startVolume[0] + Math.round(delta * maxVolume[0])));
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0);
                    int pct = Math.round((nextVol * 100f) / maxVolume[0]);
                    showGestureBadge("Volume " + pct + "%", true);
                    return true;
                }
            }

            return true;
        });
    }

    private void setFullscreen(boolean enable) {
        setRequestedOrientation(enable
                ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        applyFullscreenUi(enable);
    }

    private void applyFullscreenUi(boolean enable) {
        fullscreen = enable;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = enable
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            getWindow().setAttributes(lp);
        }

        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        if (enable) {
            controller.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars());
            mainPlayerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        }

        int nonPlayerVis = enable ? View.GONE : View.VISIBLE;
        searchBarContainer.setVisibility(nonPlayerVis);
        clipboardBanner.setVisibility(!enable && clipboardUrl != null ? View.VISIBLE : View.GONE);
        playerMetaContainer.setVisibility(nonPlayerVis);
        tabsContainer.setVisibility(nonPlayerVis);
        dividerLine.setVisibility(nonPlayerVis);
        if (enable) playlistHeaderBar.setVisibility(View.GONE);
        listContainer.setVisibility(nonPlayerVis);

        ViewGroup.LayoutParams frameParams = playerFrame.getLayoutParams();
        frameParams.height = enable ? ViewGroup.LayoutParams.MATCH_PARENT : defaultPlayerFrameHeightPx;
        playerFrame.setLayoutParams(frameParams);

        ViewGroup.LayoutParams sectionParams = playerSection.getLayoutParams();
        sectionParams.height = enable ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;
        playerSection.setLayoutParams(sectionParams);

        mainPlayerView.setFullscreenButtonState(enable);
        btnFullscreen.setText(enable ? "Exit Full" : "Fullscreen");
        ViewCompat.requestApplyInsets(findViewById(R.id.main_root));
    }

    private void updatePipLayout(boolean inPip) {
        int vis = inPip ? View.GONE : View.VISIBLE;
        searchBarContainer.setVisibility(vis);
        clipboardBanner.setVisibility(!inPip && clipboardUrl != null ? View.VISIBLE : View.GONE);
        playerMetaContainer.setVisibility(vis);
        tabsContainer.setVisibility(vis);
        dividerLine.setVisibility(vis);
        if (inPip) {
            playlistHeaderBar.setVisibility(View.GONE);
            playerOverlayTopBar.setVisibility(View.GONE);
            hideGestureBadgeNow();
        }
        listContainer.setVisibility(vis);

        ViewGroup.LayoutParams frameParams = playerFrame.getLayoutParams();
        frameParams.height = inPip ? ViewGroup.LayoutParams.MATCH_PARENT : defaultPlayerFrameHeightPx;
        playerFrame.setLayoutParams(frameParams);

        ViewGroup.LayoutParams sectionParams = playerSection.getLayoutParams();
        sectionParams.height = inPip ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;
        playerSection.setLayoutParams(sectionParams);

        mainPlayerView.setUseController(!inPip);
        ViewCompat.requestApplyInsets(findViewById(R.id.main_root));
    }

    private void refreshUi() {
        if (service == null) return;
        ExtractedVideo video = service.getCurrentVideo();
        boolean isLoading = service.isLoading();
        String error = service.getErrorMessage();

        if (video == null && !isLoading && error == null) {
            playerSection.setVisibility(View.GONE);
            playerOverlayTopBar.setVisibility(View.GONE);
            mainPlayerView.setPlayer(null);
            updatePipParams();
            refreshList();
            return;
        }

        playerSection.setVisibility(View.VISIBLE);
        playerLoading.setVisibility(isLoading ? View.VISIBLE : View.GONE);

        if (error != null) {
            playerError.setText(error);
            playerError.setVisibility(View.VISIBLE);
        } else {
            playerError.setVisibility(View.GONE);
        }

        boolean audioOnly = service.isAudioOnly();
        audioOnlyPlaceholder.setVisibility(audioOnly ? View.VISIBLE : View.GONE);
        mainPlayerView.setVisibility(audioOnly ? View.GONE : View.VISIBLE);
        if (audioOnly) {
            playerOverlayTopBar.setVisibility(View.GONE);
        }
        Player player = getActivePlayer();
        if (player == null) {
            mainPlayerView.setPlayer(null);
            return;
        }
        if (!audioOnly && !service.isFloatingMiniPlayerActive()) {
            if (mainPlayerView.getPlayer() != player) {
                mainPlayerView.setPlayer(player);
            }
        } else if (!isInPictureInPictureMode()) {
            mainPlayerView.setPlayer(null);
        }

        String qualityLabel = "Video";
        if (video != null) {
            String displayTitle = video.item.title;
            if (titleTranslateLangCode != null) {
                String cachedTitle = YouTubeRepository.getCachedTitleTranslation(
                        video.item.title, titleTranslateLangCode);
                if (cachedTitle != null) {
                    displayTitle = cachedTitle;
                } else {
                    YouTubeRepository.fetchTitleTranslation(
                            video.item.title,
                            titleTranslateLangCode,
                            () -> {
                                if (!isDestroyed()) refreshUi();
                            });
                }
            }
            videoTitle.setText(displayTitle);
            videoUploader.setText(video.item.uploader);
            videoStats.setText(formatVideoStats(video));
            videoStats.setVisibility(View.VISIBLE);
            if (!video.videoQualities.isEmpty()) {
                int idx = Math.min(service.getCurrentQualityIndex(), video.videoQualities.size() - 1);
                qualityLabel = video.videoQualities.get(idx).label;
            }
            modeBadge.setText(audioOnly ? "Audio Only" : qualityLabel);
            btnQuality.setText(qualityLabel);
            btnOverlayQuality.setText(qualityLabel);

            int trackCount = video.audioTracks.size();
            ExtractedVideo.AudioTrackOption activeAudio = service.getActiveAudioTrack();
            if (trackCount <= 1 || activeAudio == null) {
                btnDub.setText("Dub: Orig");
                btnDub.setTextColor(0xFFF3F4F6);
            } else if (activeAudio.isOriginal || activeAudio.sortOrder == 0) {
                btnDub.setText("Dub: Orig (" + trackCount + ")");
                btnDub.setTextColor(0xFFF3F4F6);
            } else {
                btnDub.setText("Dub: " + activeAudio.shortLabel);
                btnDub.setTextColor(0xFFFF5252);
            }
        } else {
            videoTitle.setText("Loading YouTube video…");
            videoUploader.setText("");
            videoStats.setText("");
            videoStats.setVisibility(View.GONE);
            modeBadge.setText("…");
            btnOverlayQuality.setText("HD");
            btnDub.setText("Dub: Orig");
            btnDub.setTextColor(0xFFF3F4F6);
        }
        refreshTitleTranslateButton();

        boolean ccOn = service.isSubtitlesEnabled();
        String ccTag = service.getActiveSubtitleLangTag();
        String ccText = ccOn
                ? "CC: " + (ccTag != null && !ccTag.isEmpty()
                        ? ccTag.toUpperCase(Locale.ROOT) : "ON")
                : "CC";
        btnCc.setText(ccText);
        btnOverlayCc.setText(ccText);
        int ccColor = ccOn ? 0xFFFF5252 : 0xFFF3F4F6;
        btnCc.setTextColor(ccColor);
        btnOverlayCc.setTextColor(ccColor);

        boolean looping = service.isRepeatOne();
        String loopText = looping ? "Loop ✓" : "Loop";
        btnLoop.setText(loopText);
        btnOverlayLoop.setText(loopText);
        int loopColor = looping ? 0xFFFF5252 : 0xFFF3F4F6;
        btnLoop.setTextColor(loopColor);
        btnOverlayLoop.setTextColor(loopColor);

        boolean canPrev = service.hasPrevious();
        boolean canNext = service.hasNext();
        btnPrev.setEnabled(canPrev);
        btnNext.setEnabled(canNext);
        btnOverlayPrev.setAlpha(canPrev ? 1.0f : 0.4f);
        btnOverlayNext.setAlpha(canNext ? 1.0f : 0.4f);

        String speedText = service.getPlaybackSpeed() + "x";
        btnSpeed.setText(speedText);
        btnOverlaySpeed.setText(speedText);
        btnAudioOnly.setText(audioOnly ? "Back to Video" : "Audio Only");
        btnAudioPlayPause.setText(player.isPlaying() ? "Pause" : "Play");

        updatePipParams();
        refreshList();

        if (pendingMiniPlayerAfterLoad && video != null && !isLoading) {
            pendingMiniPlayerAfterLoad = false;
            if (Settings.canDrawOverlays(this)) {
                launchFloatingMiniPlayer();
            }
        }
    }

    private void refreshList() {
        if (listLoading.getVisibility() == View.VISIBLE
                && (selectedTab == TAB_RESULTS || selectedTab == TAB_HOME || selectedTab == TAB_PLAYLISTS)) {
            return;
        }

        if (selectedTab == TAB_PLAYLISTS && activePlaylistVideos == null) {
            playlistHeaderBar.setVisibility(View.GONE);
            if (videoList.getAdapter() != playlistAdapter) {
                videoList.setAdapter(playlistAdapter);
            }
            playlistAdapter.setItems(myPlaylists);
            emptyState.setText(oAuthStore.isSignedIn()
                    ? "No playlists found on this account (or paste any YouTube playlist URL above)."
                    : "Sign in to load your YouTube playlists & Liked Videos, or paste any public YouTube playlist URL above.");
            emptyState.setVisibility(myPlaylists.isEmpty() ? View.VISIBLE : View.GONE);
            return;
        }

        if (videoList.getAdapter() != adapter) {
            videoList.setAdapter(adapter);
        }

        List<VideoItem> data;
        String actionLabel = "+ Queue";
        String emptyText;

        if (selectedTab == TAB_PLAYLISTS) {
            playlistHeaderBar.setVisibility(View.VISIBLE);
            playlistHeaderTitle.setText(activePlaylistTitle != null ? activePlaylistTitle : "Playlist");
            data = activePlaylistVideos != null ? activePlaylistVideos : List.of();
            emptyText = "This playlist has no playable videos.";
        } else {
            playlistHeaderBar.setVisibility(View.GONE);
            if (selectedTab == TAB_HOME) {
                data = homeVideos;
                emptyText = oAuthStore.isSignedIn()
                        ? "No " + homeSourceLabel + " items loaded yet."
                        : "Tap \"Sign in\" above to connect your YouTube account and load recommendations.";
            } else if (selectedTab == TAB_QUEUE) {
                data = service != null ? service.getQueue() : List.of();
                actionLabel = "Remove";
                emptyText = "Queue is empty. Tap + Queue on any video to add it.";
            } else if (selectedTab == TAB_HISTORY) {
                data = getApplication() instanceof TubePocketApp app
                        ? app.getHistoryStore().getAll()
                        : List.of();
                emptyText = "No watch history yet.";
            } else {
                if (hasSearchResults) {
                    data = searchResults;
                    emptyText = "No videos matched your search.";
                } else if (service != null && service.getCurrentVideo() != null) {
                    data = service.getCurrentVideo().relatedVideos;
                    emptyText = "No related videos available.";
                } else {
                    data = searchResults;
                    emptyText = "Search YouTube above or Share any video from the YouTube app to play ad-free.";
                }
            }
        }

        adapter.setItems(data, actionLabel);
        if (!data.isEmpty()) {
            YouTubeAccountApi.enrichVideoMetadataBatch(oAuthStore, data, () -> {
                if (!isDestroyed()) adapter.refreshAllStats();
            });
        }
        emptyState.setText(emptyText);
        emptyState.setVisibility(data.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private boolean shouldAutoEnterPip() {
        Player p = getActivePlayer();
        if (suppressAutoPip || p == null || service.isAudioOnly()
                || service.isFloatingMiniPlayerActive() || service.getCurrentVideo() == null) {
            return false;
        }
        return p.isPlaying()
                && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private void enterSystemPip() {
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return;
        if (service != null && service.isAudioOnly()) {
            service.setAudioOnlyMode(false);
        }
        enterPictureInPictureMode(buildPipParams());
    }

    private void updatePipParams() {
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return;
        if (isFinishing() || isDestroyed()) return;
        setPictureInPictureParams(buildPipParams());
    }

    @NonNull
    private PictureInPictureParams buildPipParams() {
        Rational ratio = new Rational(16, 9);
        boolean isPlaying = false;
        Player p = getActivePlayer();
        if (p != null) {
            isPlaying = p.isPlaying();
            VideoSize size = p.getVideoSize();
            if (size.width > 0 && size.height > 0) {
                float value = (float) size.width / (float) size.height;
                if (value >= 1f / 2.39f && value <= 2.39f) {
                    ratio = new Rational(size.width, size.height);
                }
            }
        }
        List<RemoteAction> actions = new ArrayList<>(3);
        actions.add(buildPipAction(1, ACTION_PIP_REWIND, R.drawable.ic_pip_rewind, "Rewind 10s"));
        actions.add(buildPipAction(
                2,
                ACTION_PIP_PLAY_PAUSE,
                isPlaying ? R.drawable.ic_pip_pause : R.drawable.ic_pip_play,
                isPlaying ? "Pause" : "Play"
        ));
        actions.add(buildPipAction(3, ACTION_PIP_AUDIO_ONLY, R.drawable.ic_headphones, "Audio Only"));

        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder()
                .setAspectRatio(ratio)
                .setActions(actions);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(shouldAutoEnterPip());
        }
        return builder.build();
    }

    @NonNull
    private RemoteAction buildPipAction(int requestCode, @NonNull String action, int iconRes, @NonNull String title) {
        Intent intent = new Intent(action).setPackage(getPackageName());
        PendingIntent pendingIntent = PendingIntent.getBroadcast(
                this,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        return new RemoteAction(Icon.createWithResource(this, iconRes), title, title, pendingIntent);
    }

    private void registerPipActionReceiver() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_PIP_REWIND);
        filter.addAction(ACTION_PIP_PLAY_PAUSE);
        filter.addAction(ACTION_PIP_AUDIO_ONLY);
        ContextCompat.registerReceiver(this, pipActionReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    private void handlePipAction(@Nullable String action) {
        if (action == null || service == null) return;
        Player p = getActivePlayer();
        if (ACTION_PIP_REWIND.equals(action)) {
            if (p != null) {
                long target = Math.max(0L, p.getCurrentPosition() - 10_000L);
                p.seekTo(target);
            }
        } else if (ACTION_PIP_PLAY_PAUSE.equals(action)) {
            if (p != null) {
                if (p.isPlaying()) {
                    p.pause();
                } else {
                    p.play();
                }
                updatePipParams();
            }
        } else if (ACTION_PIP_AUDIO_ONLY.equals(action)) {
            suppressAutoPip = true;
            pipExitPendingStop = false;
            service.setAudioOnlyMode(true);
            Toast.makeText(this, "Switched to Audio Only", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Nullable
    private static String extractIncomingRawText(@Nullable Intent intent) {
        if (intent == null) return null;
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            return intent.getData().toString();
        }
        if (Intent.ACTION_SEND.equals(action)) {
            return intent.getStringExtra(Intent.EXTRA_TEXT);
        }
        return null;
    }

    private void handleIntent(@Nullable Intent intent, boolean isNewIntent) {
        String raw = extractIncomingRawText(intent);
        if (raw == null) return;
        if (raw.startsWith("tubepocket://")) return;

        String playlistUrl = YouTubeRepository.extractPlaylistUrl(raw);
        if (playlistUrl != null) {
            openPublicPlaylist(playlistUrl);
            return;
        }

        String url = YouTubeRepository.extractYouTubeUrl(raw);
        String shortcutId = extractShortcutId(intent);
        if (url != null) {
            if (isNewIntent && service != null) {
                if (service.isFloatingMiniPlayerActive()) {
                    service.exitFloatingMiniPlayer(false);
                }
                applyShortcutAndPlay(url, shortcutId);
            } else {
                pendingLaunchUrl = url;
                pendingShortcutId = shortcutId;
            }
        }
    }

    private void updateAccountButton() {
        if (oAuthStore.isSignedIn()) {
            String name = oAuthStore.getAccountName();
            if (name != null && !name.isEmpty()) {
                btnAccount.setText(name.length() > 10 ? name.substring(0, 10) + "…" : name);
            } else {
                btnAccount.setText("Account");
            }
        } else {
            btnAccount.setText("Sign in");
        }
    }

    private void loadSignedInAccountAndFeeds() {
        if (!oAuthStore.isSignedIn()) return;
        YouTubeAccountApi.fetchAccountProfile(oAuthStore, new YouTubeAccountApi.Callback<>() {
            @Override
            public void onSuccess(@NonNull String name) {
                updateAccountButton();
            }

            @Override
            public void onError(@NonNull Throwable error) {
                updateAccountButton();
            }
        });

        YouTubeAccountApi.fetchHomeRecommendations(oAuthStore, new YouTubeAccountApi.Callback<>() {
            @Override
            public void onSuccess(@NonNull YouTubeAccountApi.HomeResult result) {
                homeSourceLabel = result.sourceLabel;
                homeVideos.clear();
                homeVideos.addAll(result.videos);
                TabLayout.Tab homeTab = tabs.getTabAt(TAB_HOME);
                if (homeTab != null) {
                    homeTab.setText("Subscriptions Feed".equals(homeSourceLabel) ? "Subs Feed" : "Home");
                }
                if (selectedTab == TAB_HOME) refreshList();
            }

            @Override
            public void onError(@NonNull Throwable error) {
                if (selectedTab == TAB_HOME) {
                    Toast.makeText(MainActivity.this,
                            "Home feed error: " + error.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }
        });

        YouTubeAccountApi.fetchMyPlaylists(oAuthStore, new YouTubeAccountApi.Callback<>() {
            @Override
            public void onSuccess(@NonNull List<PlaylistItem> playlists) {
                myPlaylists.clear();
                myPlaylists.addAll(playlists);
                if (selectedTab == TAB_PLAYLISTS && activePlaylistVideos == null) {
                    refreshList();
                }
            }

            @Override
            public void onError(@NonNull Throwable error) {
                if (selectedTab == TAB_PLAYLISTS) {
                    Toast.makeText(MainActivity.this,
                            "Playlists error: " + error.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void openAccountPlaylist(@NonNull PlaylistItem item) {
        activePlaylistTitle = item.title;
        activePlaylistVideos = new ArrayList<>();
        listLoading.setVisibility(View.VISIBLE);
        emptyState.setVisibility(View.GONE);
        playlistHeaderBar.setVisibility(View.VISIBLE);
        playlistHeaderTitle.setText(item.title);

        YouTubeAccountApi.fetchPlaylistVideos(oAuthStore, item.id, new YouTubeAccountApi.Callback<>() {
            @Override
            public void onSuccess(@NonNull List<VideoItem> result) {
                listLoading.setVisibility(View.GONE);
                activePlaylistVideos = new ArrayList<>(result);
                refreshList();
            }

            @Override
            public void onError(@NonNull Throwable error) {
                listLoading.setVisibility(View.GONE);
                Toast.makeText(MainActivity.this,
                        "Failed to load playlist: " + error.getMessage(), Toast.LENGTH_LONG).show();
                refreshList();
            }
        });
    }

    private void openPublicPlaylist(@NonNull String url) {
        TabLayout.Tab plTab = tabs.getTabAt(TAB_PLAYLISTS);
        if (plTab != null) plTab.select();
        selectedTab = TAB_PLAYLISTS;
        activePlaylistTitle = "Loading playlist…";
        activePlaylistVideos = new ArrayList<>();
        listLoading.setVisibility(View.VISIBLE);
        emptyState.setVisibility(View.GONE);
        playlistHeaderBar.setVisibility(View.VISIBLE);
        playlistHeaderTitle.setText(activePlaylistTitle);

        YouTubeRepository.loadPlaylist(url, new YouTubeRepository.Callback<>() {
            @Override
            public void onSuccess(@NonNull YouTubeRepository.PublicPlaylistResult result) {
                listLoading.setVisibility(View.GONE);
                activePlaylistTitle = result.title;
                activePlaylistVideos = new ArrayList<>(result.videos);
                refreshList();
            }

            @Override
            public void onError(@NonNull Throwable error) {
                listLoading.setVisibility(View.GONE);
                activePlaylistVideos = null;
                activePlaylistTitle = null;
                Toast.makeText(MainActivity.this,
                        "Playlist error: " + error.getMessage(), Toast.LENGTH_LONG).show();
                refreshList();
            }
        });
    }

    private void showAccountDialog() {
        if (oAuthStore.isSignedIn()) {
            String name = oAuthStore.getAccountName();
            String display = (name != null && !name.isEmpty()) ? name : "Signed in";
            String method = oAuthStore.getAuthMode() == OAuthStore.AuthMode.COOKIE
                    ? "Browser Cookies" : "Google OAuth";
            new AlertDialog.Builder(this)
                    .setTitle("YouTube Account")
                    .setMessage("Account: " + display
                            + "\nSign-in: " + method
                            + "\nFeed: " + homeSourceLabel
                            + "\nPlaylists loaded: " + myPlaylists.size())
                    .setPositiveButton("Refresh Feeds", (d, w) -> loadSignedInAccountAndFeeds())
                    .setNegativeButton("Sign Out", (d, w) -> {
                        oAuthStore.signOut();
                        homeVideos.clear();
                        myPlaylists.clear();
                        activePlaylistVideos = null;
                        activePlaylistTitle = null;
                        updateAccountButton();
                        refreshList();
                        Toast.makeText(this, "Signed out", Toast.LENGTH_SHORT).show();
                    })
                    .setNeutralButton("Close", null)
                    .show();
            return;
        }

        if (OAuthStore.hasBuiltInClient()) {
            new AlertDialog.Builder(this)
                    .setTitle("Sign in to YouTube")
                    .setMessage("Sign in with your Google account to load your Playlists, Liked Videos, and Subscriptions.")
                    .setPositiveButton("Sign in with Google", (d, w) -> startOneTapGoogleSignIn())
                    .setNeutralButton("More options", (d, w) -> showAdvancedSignInChooser())
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        showAdvancedSignInChooser();
    }

    private void showAdvancedSignInChooser() {
        String[] options = new String[]{
                "Browser Cookies (Home Recs & Watch Later)",
                "Custom OAuth (PKCE in Chrome)",
                "TV Device OAuth (Code at google.com/device)"
        };
        new AlertDialog.Builder(this)
                .setTitle("More Sign-In Options")
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        showCookieSignInDialog();
                    } else if (which == 1) {
                        showPkceOAuthDialog();
                    } else {
                        showTvDeviceOAuthDialog();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void startOneTapGoogleSignIn() {
        String cid = oAuthStore.getClientId();
        String csec = oAuthStore.getClientSecret();
        if (cid.isEmpty()) {
            showAdvancedSignInChooser();
            return;
        }

        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, pad / 2);

        TextView statusText = new TextView(this);
        statusText.setText("Opening browser…");
        statusText.setTextSize(14f);
        box.addView(statusText);

        MaterialButton btnRetry = new MaterialButton(this);
        btnRetry.setText("Try Again");
        btnRetry.setAllCaps(false);
        btnRetry.setVisibility(View.GONE);
        box.addView(btnRetry);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Signing in to YouTube")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> {
            if (activePkceManager != null) {
                activePkceManager.cancel();
                activePkceManager = null;
            }
            AuthKeepAliveService.stop(MainActivity.this);
        });

        Runnable launchAuth = () -> {
            btnRetry.setVisibility(View.GONE);
            statusText.setText("Opening browser…");
            if (activePkceManager != null) activePkceManager.cancel();
            AuthKeepAliveService.start(MainActivity.this);
            PkceOAuthManager pkce = new PkceOAuthManager();
            activePkceManager = pkce;
            pkce.startAuth(cid, csec, new PkceOAuthManager.Callback() {
                @Override
                public void onAuthUrlReady(@NonNull String authUrl) {
                    if (!dialog.isShowing()) return;
                    statusText.setText("Approve in browser to finish sign-in…");
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)));
                }

                @Override
                public void onSuccess(@NonNull DeviceOAuthManager.TokenResponse token) {
                    activePkceManager = null;
                    AuthKeepAliveService.stop(MainActivity.this);
                    oAuthStore.saveTokens(token.accessToken, token.refreshToken, token.expiresInSec);
                    if (dialog.isShowing()) dialog.dismiss();
                    updateAccountButton();
                    TabLayout.Tab homeTab = tabs.getTabAt(TAB_HOME);
                    if (homeTab != null) homeTab.select();
                    loadSignedInAccountAndFeeds();
                    Toast.makeText(MainActivity.this,
                            "Signed in to YouTube!", Toast.LENGTH_SHORT).show();
                }

                @Override
                public void onError(@NonNull Throwable error) {
                    activePkceManager = null;
                    AuthKeepAliveService.stop(MainActivity.this);
                    if (!dialog.isShowing()) return;
                    statusText.setText("Sign-in failed: " + error.getMessage());
                    btnRetry.setVisibility(View.VISIBLE);
                }
            });
        };

        btnRetry.setOnClickListener(v -> launchAuth.run());
        dialog.show();
        launchAuth.run();
    }

    private void showCookieSignInDialog() {
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, pad / 2);
        scroll.addView(box);

        TextView help = new TextView(this);
        help.setText("Paste your signed-in YouTube Cookie header or import a cookies.txt file. Works with Home Recommendations, Watch Later, Liked Videos, and Private Playlists.");
        help.setTextSize(13f);
        box.addView(help);

        EditText cookieInput = new EditText(this);
        cookieInput.setHint("Paste cookies.txt or Cookie header (needs SAPISID & SID)");
        cookieInput.setMinLines(4);
        cookieInput.setMaxLines(8);
        cookieInput.setGravity(Gravity.TOP | Gravity.START);
        cookieInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        box.addView(cookieInput);
        activeCookieInput = cookieInput;

        MaterialButton btnImport = new MaterialButton(this);
        btnImport.setText("Import cookies.txt");
        btnImport.setAllCaps(false);
        btnImport.setOnClickListener(v -> cookieFileLauncher.launch(new String[]{"text/*", "*/*"}));
        box.addView(btnImport);

        TextView errorText = new TextView(this);
        errorText.setTextColor(0xFFFF8A80);
        errorText.setTextSize(12f);
        errorText.setVisibility(View.GONE);
        box.addView(errorText);

        MaterialButton btnSignIn = new MaterialButton(this);
        btnSignIn.setText("Sign In with Cookies");
        btnSignIn.setAllCaps(false);
        box.addView(btnSignIn);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Browser Cookie Sign-In")
                .setView(scroll)
                .setNegativeButton("Cancel", null)
                .create();
        dialog.setOnDismissListener(d -> {
            if (activeCookieInput == cookieInput) activeCookieInput = null;
        });

        btnSignIn.setOnClickListener(v -> {
            try {
                YouTubeCookieAuth.ParsedCookies parsed =
                        YouTubeCookieAuth.parseInput(cookieInput.getText().toString());
                oAuthStore.saveCookieSession(parsed.cookieHeader, parsed.sapisid);
                dialog.dismiss();
                updateAccountButton();
                TabLayout.Tab homeTab = tabs.getTabAt(TAB_HOME);
                if (homeTab != null) homeTab.select();
                loadSignedInAccountAndFeeds();
                Toast.makeText(this, "Signed in with cookies!", Toast.LENGTH_SHORT).show();
            } catch (IllegalArgumentException err) {
                errorText.setText(err.getMessage());
                errorText.setVisibility(View.VISIBLE);
            }
        });

        dialog.show();
    }

    private void showPkceOAuthDialog() {
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, pad / 2);
        scroll.addView(box);

        TextView help = new TextView(this);
        help.setText("Opens Chrome with a local loopback callback (Desktop/Android OAuth Client ID, youtube.readonly). No manual code entry needed.");
        help.setTextSize(13f);
        box.addView(help);

        EditText clientIdInput = new EditText(this);
        clientIdInput.setHint("OAuth Client ID (...apps.googleusercontent.com)");
        clientIdInput.setSingleLine(true);
        clientIdInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        clientIdInput.setText(oAuthStore.getCustomClientId());
        box.addView(clientIdInput);

        EditText clientSecretInput = new EditText(this);
        clientSecretInput.setHint("Client Secret (required for Google Desktop OAuth)");
        clientSecretInput.setSingleLine(true);
        clientSecretInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        clientSecretInput.setText(oAuthStore.getCustomClientSecret());
        box.addView(clientSecretInput);

        TextView statusText = new TextView(this);
        statusText.setTextSize(13f);
        statusText.setVisibility(View.GONE);
        box.addView(statusText);

        MaterialButton btnLaunch = new MaterialButton(this);
        btnLaunch.setText("Sign In with Browser");
        btnLaunch.setAllCaps(false);
        box.addView(btnLaunch);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("1-Tap Browser OAuth (PKCE)")
                .setView(scroll)
                .setNegativeButton("Cancel", null)
                .create();
        dialog.setOnDismissListener(d -> {
            if (activePkceManager != null) {
                activePkceManager.cancel();
                activePkceManager = null;
            }
            AuthKeepAliveService.stop(MainActivity.this);
        });

        btnLaunch.setOnClickListener(v -> {
            String cid = clientIdInput.getText().toString().trim();
            String csec = clientSecretInput.getText().toString().trim();
            if (cid.isEmpty()) {
                clientIdInput.setError("Enter your OAuth Client ID");
                return;
            }
            oAuthStore.saveClientConfig(cid, csec);
            btnLaunch.setEnabled(false);
            statusText.setText("Opening browser for sign-in…");
            statusText.setVisibility(View.VISIBLE);

            if (activePkceManager != null) activePkceManager.cancel();
            AuthKeepAliveService.start(MainActivity.this);
            PkceOAuthManager pkce = new PkceOAuthManager();
            activePkceManager = pkce;
            pkce.startAuth(cid, csec, new PkceOAuthManager.Callback() {
                @Override
                public void onAuthUrlReady(@NonNull String authUrl) {
                    if (!dialog.isShowing()) return;
                    statusText.setText("Approve in browser and return to TubePocket…");
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)));
                }

                @Override
                public void onSuccess(@NonNull DeviceOAuthManager.TokenResponse token) {
                    activePkceManager = null;
                    AuthKeepAliveService.stop(MainActivity.this);
                    oAuthStore.saveTokens(token.accessToken, token.refreshToken, token.expiresInSec);
                    if (dialog.isShowing()) dialog.dismiss();
                    updateAccountButton();
                    TabLayout.Tab homeTab = tabs.getTabAt(TAB_HOME);
                    if (homeTab != null) homeTab.select();
                    loadSignedInAccountAndFeeds();
                    Toast.makeText(MainActivity.this,
                            "Signed in to YouTube!", Toast.LENGTH_SHORT).show();
                }

                @Override
                public void onError(@NonNull Throwable error) {
                    activePkceManager = null;
                    AuthKeepAliveService.stop(MainActivity.this);
                    if (!dialog.isShowing()) return;
                    btnLaunch.setEnabled(true);
                    statusText.setText("Error: " + error.getMessage());
                }
            });
        });

        dialog.show();
    }

    private void showTvDeviceOAuthDialog() {

        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, pad / 2);
        scroll.addView(box);

        TextView help = new TextView(this);
        help.setText("Use your Google Cloud Console \"TVs and Limited Input devices\" OAuth Client ID & Secret (youtube.readonly).");
        help.setTextSize(13f);
        box.addView(help);

        EditText clientIdInput = new EditText(this);
        clientIdInput.setHint("OAuth Client ID (...apps.googleusercontent.com)");
        clientIdInput.setSingleLine(true);
        clientIdInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        clientIdInput.setText(oAuthStore.getCustomClientId());
        box.addView(clientIdInput);

        EditText clientSecretInput = new EditText(this);
        clientSecretInput.setHint("Client Secret");
        clientSecretInput.setSingleLine(true);
        clientSecretInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        clientSecretInput.setText(oAuthStore.getCustomClientSecret());
        box.addView(clientSecretInput);

        TextView codeText = new TextView(this);
        codeText.setTextSize(22f);
        codeText.setGravity(Gravity.CENTER_HORIZONTAL);
        codeText.setPadding(0, pad / 2, 0, pad / 4);
        codeText.setVisibility(View.GONE);
        box.addView(codeText);

        TextView statusText = new TextView(this);
        statusText.setTextSize(13f);
        statusText.setVisibility(View.GONE);
        box.addView(statusText);

        MaterialButton btnOpenBrowser = new MaterialButton(this);
        btnOpenBrowser.setText("Copy Code & Open google.com/device");
        btnOpenBrowser.setAllCaps(false);
        btnOpenBrowser.setVisibility(View.GONE);
        box.addView(btnOpenBrowser);

        MaterialButton btnGetCode = new MaterialButton(this);
        btnGetCode.setText("Get Sign-In Code");
        btnGetCode.setAllCaps(false);
        box.addView(btnGetCode);

        AtomicBoolean cancelPoll = new AtomicBoolean(false);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("TV Device Sign-In")
                .setView(scroll)
                .setNegativeButton("Cancel", null)
                .create();
        dialog.setOnDismissListener(d -> cancelPoll.set(true));

        btnGetCode.setOnClickListener(v -> {
            String cid = clientIdInput.getText().toString().trim();
            String csec = clientSecretInput.getText().toString().trim();
            if (cid.isEmpty()) {
                clientIdInput.setError("Enter your TV OAuth Client ID");
                return;
            }
            oAuthStore.saveClientConfig(cid, csec);
            btnGetCode.setEnabled(false);
            statusText.setText("Requesting sign-in code…");
            statusText.setVisibility(View.VISIBLE);

            DeviceOAuthManager.requestDeviceCode(cid, new DeviceOAuthManager.Callback<>() {
                @Override
                public void onSuccess(@NonNull DeviceOAuthManager.DeviceCodeResponse codeResp) {
                    if (cancelPoll.get() || !dialog.isShowing()) return;
                    codeText.setText(codeResp.userCode);
                    codeText.setVisibility(View.VISIBLE);
                    statusText.setText("Open " + codeResp.verificationUrl
                            + " and enter the code above. Waiting for approval…");
                    btnOpenBrowser.setVisibility(View.VISIBLE);
                    btnOpenBrowser.setOnClickListener(b -> {
                        ClipboardManager cm = getSystemService(ClipboardManager.class);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("Google Device Code", codeResp.userCode));
                        }
                        Toast.makeText(MainActivity.this, "Code copied: " + codeResp.userCode,
                                Toast.LENGTH_SHORT).show();
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(codeResp.verificationUrl)));
                    });

                    DeviceOAuthManager.pollForToken(
                            cid,
                            csec,
                            codeResp.deviceCode,
                            codeResp.intervalSec,
                            codeResp.expiresInSec,
                            cancelPoll,
                            new DeviceOAuthManager.Callback<>() {
                                @Override
                                public void onSuccess(@NonNull DeviceOAuthManager.TokenResponse token) {
                                    oAuthStore.saveTokens(token.accessToken, token.refreshToken, token.expiresInSec);
                                    if (dialog.isShowing()) dialog.dismiss();
                                    updateAccountButton();
                                    TabLayout.Tab homeTab = tabs.getTabAt(TAB_HOME);
                                    if (homeTab != null) homeTab.select();
                                    loadSignedInAccountAndFeeds();
                                    Toast.makeText(MainActivity.this,
                                            "Signed in to YouTube!", Toast.LENGTH_SHORT).show();
                                }

                                @Override
                                public void onError(@NonNull Throwable error) {
                                    if (cancelPoll.get()) return;
                                    btnGetCode.setEnabled(true);
                                    statusText.setText("Error: " + error.getMessage());
                                }
                            });
                }

                @Override
                public void onError(@NonNull Throwable error) {
                    if (cancelPoll.get()) return;
                    btnGetCode.setEnabled(true);
                    statusText.setText("Error: " + error.getMessage());
                }
            });
        });

        dialog.show();
    }

    @Nullable
    private static String extractShortcutId(@Nullable Intent intent) {
        if (intent == null) return null;
        String id = intent.getStringExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID);
        if (id == null) {
            id = intent.getStringExtra("android.intent.extra.shortcut.ID");
        }
        return id;
    }

    private void applyShortcutAndPlay(@NonNull String url, @Nullable String shortcutId) {
        hasSearchResults = false;
        TabLayout.Tab firstTab = tabs.getTabAt(TAB_RESULTS);
        if (firstTab != null) {
            firstTab.setText("Up Next");
        }
        if (service == null) {
            pendingLaunchUrl = url;
            pendingShortcutId = shortcutId;
            return;
        }
        if (TubePocketApp.SHORTCUT_AUDIO.equals(shortcutId)) {
            pendingMiniPlayerAfterLoad = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            }
            service.setAudioOnlyMode(true);
        } else if (TubePocketApp.SHORTCUT_MINI.equals(shortcutId)) {
            service.setAudioOnlyMode(false);
            pendingMiniPlayerAfterLoad = true;
        } else {
            pendingMiniPlayerAfterLoad = false;
            service.setAudioOnlyMode(false);
        }
        service.loadAndPlay(url);
    }

    private void checkClipboardForYouTubeUrl() {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null || !clipboard.hasPrimaryClip()) return;
        ClipData clip = clipboard.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return;
        CharSequence text = clip.getItemAt(0).coerceToText(this);
        if (text == null) return;
        String found = YouTubeRepository.extractYouTubeUrl(text.toString());
        if (found == null) return;
        if (found.equals(lastDismissedClipboardUrl)) return;
        if (service != null) {
            if (found.equals(service.getPendingUrl())) return;
            ExtractedVideo current = service.getCurrentVideo();
            if (current != null && found.equals(current.item.url)) return;
        }
        clipboardUrl = found;
        clipboardLabel.setText("Copied: " + found);
        clipboardBanner.setVisibility(View.VISIBLE);
    }

    private void dismissClipboardBanner(@Nullable String url) {
        if (url != null) {
            lastDismissedClipboardUrl = url;
        }
        clipboardUrl = null;
        clipboardBanner.setVisibility(View.GONE);
    }

    private void hideKeyboard() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) {
            imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
    }
}
