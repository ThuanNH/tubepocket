package vn.local.tubepocket.ui;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.Rational;
import android.util.TypedValue;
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
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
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
import androidx.appcompat.widget.SwitchCompat;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.content.ContextCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.lifecycle.Lifecycle;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import android.widget.ImageButton;
import android.widget.SeekBar;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.tabs.TabLayout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import vn.local.tubepocket.R;
import vn.local.tubepocket.TubePocketApp;
import vn.local.tubepocket.auth.OAuthStore;
import vn.local.tubepocket.auth.YouTubeCookieAuth;
import vn.local.tubepocket.data.LocalPlaylistStore;
import vn.local.tubepocket.data.PlaylistItem;
import vn.local.tubepocket.data.QueueStore;
import vn.local.tubepocket.data.VideoItem;
import vn.local.tubepocket.extractor.ExtractedVideo;
import vn.local.tubepocket.extractor.YouTubeAccountApi;
import vn.local.tubepocket.extractor.PublicShortsFeed;
import vn.local.tubepocket.extractor.YouTubeRepository;
import vn.local.tubepocket.playback.PlaybackService;
import vn.local.tubepocket.playback.PlaybackDiagnostics;
import vn.local.tubepocket.playback.OfflineStore;
import vn.local.tubepocket.playback.OfflineQueueService;
import vn.local.tubepocket.share.ApkShareServer;
import vn.local.tubepocket.share.BundledApks;
import vn.local.tubepocket.share.CarReceiverServer;
import vn.local.tubepocket.share.CarRemoteClient;
import vn.local.tubepocket.share.LocalNetworkUtil;
import vn.local.tubepocket.share.QrBitmapUtil;

@OptIn(markerClass = UnstableApi.class)
public final class MainActivity extends AppCompatActivity implements PlaybackService.StateListener {
    private static final int TAB_HOME = 0;
    private static final int TAB_SHORTS = 1;
    private static final int TAB_PLAYLISTS = 2;
    private static final int TAB_RESULTS = 3;
    private static final int TAB_QUEUE = 4;
    private static final int TAB_HISTORY = 5;
    private static final int TAB_SEARCH = 6;
    private static final float[] SPEEDS = {0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
    private static final String PREFS_UI = "tubepocket_ui";
    private static final String KEY_VOICE_LANG = "voice_search_lang";
    private static final String DEFAULT_VOICE_LANG = "vi-VN";
    private static final String KEY_BATTERY_OPT_PROMPTED = "battery_opt_prompted";
    private static final String KEY_CAR_HOST = "car_target_host";
    private static final String KEY_CAR_PORT = "car_target_port";
    private static final String KEY_CAR_NAME = "car_target_name";
    private static final String KEY_AUTO_START_HOST = "auto_start_car_host";
    private boolean autoStartHostChecked = false;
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

    private View topHeaderContainer;
    private TextView headerInfo;
    private View carStatusBar;
    private TextView carStatusLabel;
    private TextView btnCarBarPrimary;
    private TextView btnCarBarAction;
    private View voiceListeningBar;
    private View voiceLevelBar;
    private TextView voiceListeningLabel;
    private TextView btnVoiceStop;
    private EditText searchInput;
    private ImageButton btnVoiceSearch;
    private TextView btnVoiceLang;
    private MaterialButton btnAccount;
    private View clipboardBanner;
    private TextView clipboardLabel;
    private View carRemotePanel;
    private TextView remoteDeviceLabel;
    private TextView remoteStateBadge;
    private TextView btnRemoteDisconnect;
    private TextView remoteTitle;
    private TextView remoteMeta;
    private TextView remoteQualityBadge;
    private TextView remoteStats;
    private TextView remoteTimePos;
    private SeekBar remoteSeekBar;
    private TextView remoteTimeDur;
    private MaterialButton btnRemotePrev;
    private MaterialButton btnRemoteBack;
    private MaterialButton btnRemotePlayPause;
    private MaterialButton btnRemoteFwd;
    private MaterialButton btnRemoteNext;
    private MaterialButton btnRemoteQuality;
    private MaterialButton btnRemoteSpeed;
    private MaterialButton btnRemoteDub;
    private MaterialButton btnRemoteCc;
    private MaterialButton btnRemoteLoop;
    private MaterialButton btnRemoteAudio;
    private MaterialButton btnRemoteMini;
    private MaterialButton btnRemoteFullscreen;
    private TextView remoteVolLabel;
    private SeekBar remoteVolumeBar;
    private View playerSection;
    private FrameLayout playerFrame;
    private PlayerView mainPlayerView;
    private View playerOverlayTopBar;
    private View mobileControls;
    private ImageButton mobilePlayPause;
    private View mobileRewind, mobileForward, mobilePrev, mobileNext;
    private TextView mobileTime;
    private SeekBar mobileProgress;
    private boolean mobileScrubbing;
    private boolean mobilePlayIconShowsPause;
    private final Runnable mobileProgressTick = this::refreshMobileProgress;
    private View mobileDownloadButton;
    private ExtractedVideo downloadReadyVideo;
    private boolean fullscreenControlsHidden;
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
    private TextView ageBadge;
    private TextView modeBadge;
    private TextView videoStats;
    private MaterialButton btnComments;
    private LinearLayout playerStage;
    private FrameLayout playerCommentsDock;
    private View queueBrowseButton;
    private View btnPlayerQueue;
    @Nullable private View queueDockView;
    @Nullable private VideoCommentsDialog commentsDialog;
    private TextView playerError;
    private MaterialButton btnHandoffToReceiver;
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
    private TextView btnRefresh;
    private TextView btnCarShare;
    private TextView btnTitleTranslate;
    private View dividerLine;
    private View playlistHeaderBar;
    private TextView playlistHeaderTitle;
    private MaterialButton btnPlaylistDelete;
    private View queueHeaderBar;
    private TextView queueHeaderTitle;
    private MaterialButton btnQueueClear;
    private View listContainer;
    private AppBarLayout mainAppBar;
    private RecyclerView videoList;
    private TextView emptyState;
    private ProgressBar listLoading;
    private TextView browseHeading;

    private VideoListAdapter adapter;
    private PlaylistAdapter playlistAdapter;
    private final List<VideoItem> searchResults = new ArrayList<>();
    private final List<VideoItem> homeVideos = new ArrayList<>();
    private final List<VideoItem> shortVideos = new ArrayList<>();
    @Nullable private YouTubeAccountApi.HomeResult homeCursor;
    private final java.util.HashSet<String> consumedFeedTokens = new java.util.HashSet<>();
    private int homeFeedGeneration;
    private int searchGeneration;
    private boolean searchPending;
    private boolean searchFailed;
    private int playlistGeneration;
    private boolean playlistPending;
    private int emptyFeedPages;
    private boolean homeFeedLoading;
    private boolean moreFeedLoading;
    private boolean moreFeedFailed;
    private final List<PlaylistItem> myPlaylists = new ArrayList<>();
    @Nullable private List<VideoItem> activePlaylistVideos;
    @Nullable private String activePlaylistTitle;
    @Nullable private String activeLocalPlaylistId;
    @Nullable private PlaylistItem activeRemotePlaylist;
    private String homeSourceLabel = "Home Recommendations";
    private int selectedTab = TAB_HOME;
    private int defaultPlayerFrameHeightPx;
    private boolean fullscreen;
    private boolean portraitFullscreen;
    private boolean suppressAutoPip;
    private boolean inPipMode;
    private boolean pipExitPendingStop;
    @Nullable private Player voicePausedPlayer;
    @Nullable private MediaItem voicePausedItem;
    private boolean voiceResumeRequested;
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
    private final ShortsSequence shortsViewer = new ShortsSequence();
    @Nullable private String pendingShortUrl;
    private boolean nextShortRequested;
    @Nullable private PublicShortsFeed.Page shortFeedCursor;
    private final java.util.HashSet<String> consumedShortPages = new java.util.HashSet<>();
    private boolean shortFeedLoading;
    private boolean shortFeedExhausted;
    private boolean shortFeedNeedsRetry;
    private int shortFeedGeneration;
    private int emptyShortPages;
    private boolean programmaticLandscapeExit;
    @Nullable private String pendingLaunchUrl;
    @Nullable private String pendingShortcutId;
    @Nullable private String pendingPlaylistUrl;
    private boolean pendingMiniPlayerAfterLoad;
    @Nullable private String clipboardUrl;
    @Nullable private String lastDismissedClipboardUrl;
    @Nullable private EditText activeCookieInput;
    @Nullable private SpeechRecognizer inAppSpeechRecognizer;
    private boolean isVoiceListening;
    @Nullable private VoiceEndpoint voiceEndpoint;
    @Nullable private Runnable voiceDeadline;
    @Nullable private CarRemoteClient.StatusInfo lastRemoteStatus;
    private long remoteDisplayPosMs;
    private boolean isRemoteSeeking;
    private boolean isRemoteVolSeeking;
    private boolean isActivityResumed;
    private boolean remotePollInFlight;
    private boolean remoteSyncScheduled;
    private final Runnable remotePollRunnable = this::pollRemoteStatusOnce;
    private final Runnable remoteTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isActivityResumed || !isConnectedToCarReceiver()
                    || lastRemoteStatus == null || !lastRemoteStatus.isPlaying || isRemoteSeeking) {
                return;
            }
            long dur = lastRemoteStatus.durationMs;
            remoteDisplayPosMs = dur > 0L
                    ? Math.min(dur, remoteDisplayPosMs + 1000L)
                    : remoteDisplayPosMs + 1000L;
            updateRemoteProgressViews(remoteDisplayPosMs, dur);
            uiHandler.postDelayed(this, 1000L);
        }
    };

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

    private final ActivityResultLauncher<Intent> webSignInLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && oAuthStore.isSignedIn()) {
                    updateAccountButton();
                    loadSignedInAccountAndFeeds();
                    if (service != null && service.getPendingUrl() != null && service.getCurrentVideo() == null) {
                        service.loadAndPlay(service.getPendingUrl());
                    }
                }
            });

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (!granted) {
                    Toast.makeText(this, "Notification permission helps keep background controls visible.",
                            Toast.LENGTH_SHORT).show();
                }
            });

    private final ActivityResultLauncher<String> audioPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    startInAppSpeechRecognizer();
                } else {
                    launchExternalVoiceIntent();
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
                            clearVoicePlaybackPause();
                            searchInput.setText(spoken);
                            searchInput.setSelection(spoken.length());
                            submitSearchOrUrl();
                            return;
                        }
                    }
                }
                requestVoicePlaybackResume();
            });

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (!(binder instanceof PlaybackService.LocalBinder localBinder)) return;
            service = localBinder.getService();
            service.setShortsUiResumed(isActivityResumed);
            bound = true;
            service.addListener(MainActivity.this);
            service.setRemoteUiActionHandler(new PlaybackService.RemoteUiActionHandler() {
                @Override
                public boolean isReceiverFullscreen() {
                    return fullscreen;
                }

                @Override
                public void onRemoteToggleFullscreen() {
                    setFullscreen(!fullscreen);
                }

                @Override
                public void onRemoteToggleMiniPlayer() {
                    onMiniPlayerClicked();
                }
            });
            restoreFloatingPlayerIfNeeded();
            if (!autoStartHostChecked) {
                autoStartHostChecked = true;
                if (isAutoStartHostEnabled()
                        && getSavedCarHostPort() == null
                        && !service.isCarReceiverActive()) {
                    service.startCarReceiver();
                }
            }
            if (pendingShortUrl != null && shortsViewer.isActive()) {
                String url = pendingShortUrl;
                pendingShortUrl = null;
                service.playShortClip(url);
            } else if (pendingLaunchUrl != null) {
                clearVoicePlaybackPause();
                String url = pendingLaunchUrl;
                String shortcutId = pendingShortcutId;
                pendingLaunchUrl = null;
                pendingShortcutId = null;
                applyShortcutAndPlay(url, shortcutId);
            }
            resumeVoicePlaybackIfPossible();
            refreshUi();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            closeVideoComments();
            // Android still owns the binding and will reconnect; onStop must unbind it.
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
        refreshCarModeUi();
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
        // Browsing alone does not start a sticky playback service.
        bound = bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE);
        if (service != null) {
            restoreFloatingPlayerIfNeeded();
            refreshUi();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        pipExitPendingStop = false;
        isActivityResumed = true;
        if (service != null) service.setShortsUiResumed(true);
        resumeVoicePlaybackIfPossible();
        syncRemotePollingState();
        updateMobileControls(getActivePlayer());
    }

    @Override
    protected void onPause() {
        super.onPause();
        isActivityResumed = false;
        nextShortRequested = false;
        if (service != null) service.setShortsUiResumed(false);
        uiHandler.removeCallbacks(mobileProgressTick);
        stopRemoteSyncLoops();
    }

    private void restoreFloatingPlayerIfNeeded() {
        if (service == null) return;
        if (service.isFloatingMiniPlayerActive()) {
            service.exitFloatingMiniPlayer(false);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        closeVideoComments();
        closeQueueDock();
        isActivityResumed = false;
        stopRemoteSyncLoops();
        stopInAppSpeechRecognizer(inAppSpeechRecognizer != null);
        PlaybackService activeService = service;
        boolean stopForDismiss = isFinishing() || pipExitPendingStop;
        pipExitPendingStop = false;
        if (!isInPictureInPictureMode()) {
            mainPlayerView.setPlayer(null);
        }
        mobileControls.setVisibility(View.GONE);
        uiHandler.removeCallbacks(mobileProgressTick);
        if (activeService != null) {
            activeService.setRemoteUiActionHandler(null);
            activeService.removeListener(this);
            if (!isChangingConfigurations() && !isInPictureInPictureMode()) {
                if (stopForDismiss) stopPlaybackIfNotBackground(activeService);
                else activeService.pauseHiddenLocalVideo();
            }
        }
        if (bound) {
            unbindService(connection);
            bound = false;
        }
        service = null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (mainPlayerView != null) {
            mainPlayerView.setKeepScreenOn(false);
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
        closeVideoComments();
        closeQueueDock();
        isActivityResumed = false;
        stopRemoteSyncLoops();
        stopInAppSpeechRecognizer(false);
        uiHandler.removeCallbacks(hideGestureBadgeTask);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (mainPlayerView != null) {
            mainPlayerView.setKeepScreenOn(false);
        }
        activeCookieInput = null;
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
        closeVideoComments();
        closeQueueDock();
        updateBrowseSpan(newConfig.screenWidthDp);
        applyTabletHeader(newConfig);
        if (queueBrowseButton != null && selectedTab == TAB_QUEUE && adapter != null) refreshList();
        if (isInPictureInPictureMode() || service == null
                || service.getCurrentVideo() == null || service.isAudioOnly()) {
            return;
        }
        boolean isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (isLandscape && !fullscreen && !programmaticLandscapeExit) {
            if (!isKnownShort(service.getCurrentVideo().item)) applyFullscreenUi(true);
        } else if (!isLandscape) {
            programmaticLandscapeExit = false;
            if (fullscreen && !portraitFullscreen) setFullscreen(false);
        }
        if (!fullscreen) {
            updateNonFullscreenPlayerHeight();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, @NonNull Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        boolean wasInPip = inPipMode;
        inPipMode = isInPictureInPictureMode;
        if (inPipMode) {
            closeVideoComments();
            closeQueueDock();
        }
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
        topHeaderContainer = findViewById(R.id.top_header_container);
        headerInfo = findViewById(R.id.header_info);
        carStatusBar = findViewById(R.id.car_status_bar);
        carStatusLabel = findViewById(R.id.car_status_label);
        btnCarBarPrimary = findViewById(R.id.btn_car_bar_primary);
        btnCarBarAction = findViewById(R.id.btn_car_bar_action);
        voiceListeningBar = findViewById(R.id.voice_listening_bar);
        voiceLevelBar = findViewById(R.id.voice_level_bar);
        voiceListeningLabel = findViewById(R.id.voice_listening_label);
        btnVoiceStop = findViewById(R.id.btn_voice_stop);
        searchInput = findViewById(R.id.search_input);
        btnVoiceSearch = findViewById(R.id.btn_voice_search);
        btnVoiceLang = findViewById(R.id.btn_voice_lang);
        btnAccount = findViewById(R.id.btn_account);
        clipboardBanner = findViewById(R.id.clipboard_banner);
        clipboardLabel = findViewById(R.id.clipboard_label);
        carRemotePanel = findViewById(R.id.car_remote_panel);
        remoteDeviceLabel = findViewById(R.id.remote_device_label);
        remoteStateBadge = findViewById(R.id.remote_state_badge);
        btnRemoteDisconnect = findViewById(R.id.btn_remote_disconnect);
        remoteTitle = findViewById(R.id.remote_title);
        remoteMeta = findViewById(R.id.remote_meta);
        remoteQualityBadge = findViewById(R.id.remote_quality_badge);
        remoteStats = findViewById(R.id.remote_stats);
        remoteTimePos = findViewById(R.id.remote_time_pos);
        remoteSeekBar = findViewById(R.id.remote_seek_bar);
        remoteTimeDur = findViewById(R.id.remote_time_dur);
        btnRemotePrev = findViewById(R.id.btn_remote_prev);
        btnRemoteBack = findViewById(R.id.btn_remote_back);
        btnRemotePlayPause = findViewById(R.id.btn_remote_play_pause);
        btnRemoteFwd = findViewById(R.id.btn_remote_fwd);
        btnRemoteNext = findViewById(R.id.btn_remote_next);
        btnRemoteQuality = findViewById(R.id.btn_remote_quality);
        btnRemoteSpeed = findViewById(R.id.btn_remote_speed);
        btnRemoteDub = findViewById(R.id.btn_remote_dub);
        btnRemoteCc = findViewById(R.id.btn_remote_cc);
        btnRemoteLoop = findViewById(R.id.btn_remote_loop);
        btnRemoteAudio = findViewById(R.id.btn_remote_audio);
        btnRemoteMini = findViewById(R.id.btn_remote_mini);
        btnRemoteFullscreen = findViewById(R.id.btn_remote_fullscreen);
        remoteVolLabel = findViewById(R.id.remote_vol_label);
        remoteVolumeBar = findViewById(R.id.remote_volume_bar);
        playerSection = findViewById(R.id.player_section);
        playerFrame = findViewById(R.id.player_frame);
        playerStage = findViewById(R.id.player_stage);
        playerCommentsDock = findViewById(R.id.player_comments_dock);
        mainPlayerView = findViewById(R.id.main_player_view);
        playerOverlayTopBar = findViewById(R.id.player_overlay_top_bar);
        mobileControls = findViewById(R.id.mobile_playback_controls);
        mobileDownloadButton = mobileControls.findViewById(R.id.tp_phone_download_button);
        mobilePlayPause = mobileControls.findViewById(R.id.tp_phone_play_pause);
        mobileRewind = mobileControls.findViewById(R.id.tp_phone_rew);
        mobileForward = mobileControls.findViewById(R.id.tp_phone_ffwd);
        mobileProgress = mobileControls.findViewById(R.id.tp_phone_progress);
        mobileTime = mobileControls.findViewById(R.id.tp_phone_time);
        mobilePrev = mobileControls.findViewById(R.id.tp_phone_prev);
        mobileNext = mobileControls.findViewById(R.id.tp_phone_next);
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
        ageBadge = findViewById(R.id.age_badge);
        modeBadge = findViewById(R.id.mode_badge);
        videoStats = findViewById(R.id.video_stats);
        btnComments = findViewById(R.id.btn_comments);
        btnPlayerQueue = findViewById(R.id.btn_player_queue);
        btnPlayerQueue.setOnClickListener(v -> {
            if (queueDockView == null) showQueueDock();
            else closeQueueDock();
        });
        playerError = findViewById(R.id.player_error);
        btnHandoffToReceiver = findViewById(R.id.btn_handoff_to_receiver);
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
        btnRefresh = findViewById(R.id.btn_refresh);
        btnCarShare = findViewById(R.id.btn_car_share);
        btnTitleTranslate = findViewById(R.id.btn_title_translate);
        dividerLine = findViewById(R.id.divider_line);
        playlistHeaderBar = findViewById(R.id.playlist_header_bar);
        playlistHeaderTitle = findViewById(R.id.playlist_header_title);
        btnPlaylistDelete = findViewById(R.id.btn_playlist_delete);
        queueHeaderBar = findViewById(R.id.queue_header_bar);
        queueHeaderTitle = findViewById(R.id.queue_header_title);
        btnQueueClear = findViewById(R.id.btn_queue_clear);
        listContainer = findViewById(R.id.list_container);
        mainAppBar = findViewById(R.id.main_appbar);
        videoList = findViewById(R.id.video_list);
        emptyState = findViewById(R.id.empty_state);
        queueBrowseButton = findViewById(R.id.btn_queue_browse);
        queueBrowseButton.setOnClickListener(v -> openGuestHomeTab(TAB_HOME));
        applyTabletHeader(getResources().getConfiguration());
        listLoading = findViewById(R.id.list_loading);

        if (mainAppBar != null
                && mainAppBar.getLayoutParams() instanceof CoordinatorLayout.LayoutParams appBarLp) {
            AppBarLayout.Behavior behavior = new AppBarLayout.Behavior();
            behavior.setDragCallback(new AppBarLayout.Behavior.DragCallback() {
                @Override
                public boolean canDrag(@NonNull AppBarLayout appBarLayout) {
                    return !fullscreen && !isInPictureInPictureMode();
                }
            });
            appBarLp.setBehavior(behavior);
            mainAppBar.setLayoutParams(appBarLp);
        }

        defaultPlayerFrameHeightPx = playerFrame.getLayoutParams().height;
        playerFrame.addOnLayoutChangeListener((v, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            if (!fullscreen && !isInPictureInPictureMode()
                    && (right - left) != (oldRight - oldLeft)) {
                v.post(this::updateNonFullscreenPlayerHeight);
            }
        });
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
            return WindowInsetsCompat.CONSUMED;
        });
    }

    private void setupTabs() {
        tabs.addTab(tabs.newTab().setText(R.string.tp_home));
        tabs.addTab(tabs.newTab().setText(R.string.tp_shorts));
        tabs.addTab(tabs.newTab().setText(R.string.tp_playlists));
        tabs.addTab(tabs.newTab().setText(R.string.tp_up_next));
        tabs.addTab(tabs.newTab().setText(R.string.tp_queue));
        tabs.addTab(tabs.newTab().setText(R.string.tp_history));
        tabs.addTab(tabs.newTab().setText(isWideLayout(getResources().getConfiguration()) ? R.string.tp_tablet_results : R.string.tp_search));
        TabLayout.Tab defaultTab = tabs.getTabAt(selectedTab);
        if (defaultTab != null) defaultTab.select();
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                selectedTab = tab.getPosition();
                refreshList();
                if (videoList != null) videoList.scrollToPosition(0);
                if (isHomeFeedTab()) onHomeFeedTabSelected();
            }

            @Override public void onTabUnselected(TabLayout.Tab tab) {}
            @Override public void onTabReselected(TabLayout.Tab tab) { refreshList(); }
        });
    }

    private void setupRecycler() {
        adapter = new VideoListAdapter(new VideoListAdapter.Listener() {
            @Override
            public void onItemClick(@NonNull VideoItem item) {
                playUrl(item.url, selectedTab == TAB_QUEUE);
            }

            @Override
            public void onTitleClick(@NonNull View anchor, @NonNull VideoItem item) {
                PopupMenu menu = new PopupMenu(MainActivity.this, anchor);
                boolean fromQueue = selectedTab == TAB_QUEUE;
                menu.getMenu().add(R.string.tp_play_video).setOnMenuItemClickListener(action -> {
                    playUrl(item.url, fromQueue);
                    return true;
                });
                addCopyActions(menu, item.extractVideoId(), item.url);
                menu.show();
            }

            @Override
            public void onActionClick(@NonNull VideoItem item) {
                if (selectedTab == TAB_PLAYLISTS && activeLocalPlaylistId != null) {
                    if (getApplication() instanceof TubePocketApp app
                            && app.getLocalPlaylistStore().removeVideo(activeLocalPlaylistId, item)) {
                        activePlaylistVideos = new ArrayList<>(
                                app.getLocalPlaylistStore().getVideos(activeLocalPlaylistId));
                        Toast.makeText(MainActivity.this, "Removed from playlist", Toast.LENGTH_SHORT).show();
                        refreshList();
                    }
                    return;
                }
                if (selectedTab != TAB_QUEUE && isConnectedToCarReceiver()) {
                    CarRemoteClient.HostPort hp = getSavedCarHostPort();
                    if (hp != null) {
                        sendQueueToCar(hp, item);
                        return;
                    }
                }
                if (selectedTab == TAB_QUEUE) {
                    removeQueueVideoItem(item);
                } else {
                    enqueueVideoItem(item);
                }
                refreshList();
            }

            @Override
            public void onItemLongClick(@NonNull VideoItem item) {
                showVideoActionsDialog(item);
            }
        });
        playlistAdapter = new PlaylistAdapter(this::openAccountPlaylist);
        browseHeading = findViewById(R.id.browse_heading);
        videoList.setLayoutManager(new GridLayoutManager(this, browseSpan(getResources().getConfiguration().screenWidthDp)));
        videoList.setAdapter(adapter);
        videoList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView recycler, int dx, int dy) {
                if (dy > 0 && isHomeFeedTab()) {
                    emptyFeedPages = 0;
                    loadNextFeedIfNeeded(true);
                }
            }
        });
    }

    private static int browseSpan(int widthDp) {
        if (widthDp >= 1100) return 3;
        return widthDp >= 640 ? 2 : 1;
    }

    private static boolean isWideLayout(Configuration config) {
        return config.orientation == Configuration.ORIENTATION_LANDSCAPE
                && config.screenWidthDp >= 840 && config.screenHeightDp >= 480;
    }

    private void applyTabletHeader(Configuration config) {
        LinearLayout top = findViewById(R.id.top_header_container);
        LinearLayout actions = findViewById(R.id.top_account_bar);
        LinearLayout search = findViewById(R.id.search_bar_container);
        if (top == null || actions == null || search == null || headerInfo == null) return;
        boolean wide = isWideLayout(config);
        ViewGroup destination = wide ? actions : top;
        if (search.getParent() != destination) {
            View focused = search.findFocus();
            if (search.getParent() instanceof ViewGroup parent) parent.removeView(search);
            float density = getResources().getDisplayMetrics().density;
            int gutter = Math.round(10 * density);
            if (wide) {
                LinearLayout.LayoutParams titleParams = (LinearLayout.LayoutParams) headerInfo.getLayoutParams();
                titleParams.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                titleParams.weight = 0;
                headerInfo.setMaxWidth(Math.round(170 * density));
                headerInfo.setLayoutParams(titleParams);
                search.setPaddingRelative(gutter, 0, gutter, 0);
                searchInput.setBackgroundResource(R.drawable.tp_tablet_search_surface);
                actions.addView(search, 1, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            } else {
                LinearLayout.LayoutParams titleParams = (LinearLayout.LayoutParams) headerInfo.getLayoutParams();
                titleParams.width = 0;
                titleParams.weight = 1f;
                headerInfo.setMaxWidth(Integer.MAX_VALUE);
                headerInfo.setLayoutParams(titleParams);
                search.setPaddingRelative(gutter, Math.round(2 * density),
                        gutter, Math.round(8 * density));
                searchInput.setBackgroundResource(R.drawable.bg_pill);
                top.addView(search, top.indexOfChild(actions) + 1, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            if (focused != null) focused.requestFocus();
        }
        if (tabs != null) {
            TabLayout.Tab searchTab = tabs.getTabAt(TAB_SEARCH);
            if (searchTab != null) searchTab.setText(wide ? R.string.tp_tablet_results : R.string.tp_search);
        }
    }

    private void updateBrowseSpan(int widthDp) {
        if (videoList != null && videoList.getLayoutManager() instanceof GridLayoutManager grid) {
            int span = browseSpan(widthDp);
            if (span != grid.getSpanCount()) grid.setSpanCount(span);
        }
    }

    private void setupActions() {
        btnAccount.setOnClickListener(v -> showAccountDialog());
        if (btnRefresh != null) {
            btnRefresh.setOnClickListener(v -> handleRefreshAction());
        }
        videoTitle.setOnClickListener(this::showPlayingTitleMenu);
        btnComments.setOnClickListener(v -> showVideoComments());
        mobileControls.findViewById(R.id.tp_fullscreen_title).setOnClickListener(this::showPlayingTitleMenu);
        if (btnQueueClear != null) {
            btnQueueClear.setOnClickListener(v -> confirmClearQueue());
        }
        if (btnPlaylistDelete != null) {
            btnPlaylistDelete.setOnClickListener(v -> confirmDeleteActiveLocalPlaylist());
        }
        playerError.setOnClickListener(v -> {
            CharSequence txt = playerError.getText();
            if (txt != null && txt.toString().contains("Browser Sign-In")) {
                launchYouTubeWebSignIn();
            }
        });
        btnVoiceSearch.setOnClickListener(v -> startVoiceSearch());
        btnVoiceSearch.setOnLongClickListener(v -> {
            showVoiceLanguageDialog(true);
            return true;
        });
        if (btnVoiceStop != null) {
            btnVoiceStop.setOnClickListener(v -> finishActiveVoiceSearch());
        }
        setupRemotePanelActions();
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
            if (!stepShorts(-1) && service != null) service.skipToPrevious();
        });
        btnNext.setOnClickListener(v -> {
            if (!stepShorts(1) && service != null) service.skipToNext();
        });
        btnDub.setOnClickListener(v -> showDubDialog());
        btnCc.setOnClickListener(v -> showSubtitleDialog());
        btnCarShare.setOnClickListener(v -> showCarAndShareDialog());
        btnTitleTranslate.setOnClickListener(v -> showTitleTranslationDialog());
        btnLoop.setOnClickListener(v -> {
            if (service != null) service.setRepeatOne(!service.isRepeatOne());
        });

        btnOverlayPrev.setOnClickListener(v -> {
            if (!stepShorts(-1) && service != null) service.skipToPrevious();
        });
        btnOverlayNext.setOnClickListener(v -> {
            if (!stepShorts(1) && service != null) service.skipToNext();
        });
        btnOverlayCc.setOnClickListener(v -> showSubtitleDialog());
        btnOverlayQuality.setOnClickListener(v -> showQualityMenu(v));
        btnOverlaySpeed.setOnClickListener(v -> showSpeedMenu(v));
        btnOverlayLoop.setOnClickListener(v -> {
            if (service != null) service.setRepeatOne(!service.isRepeatOne());
        });

        btnMiniPlayer.setIconResource(R.drawable.tp_phone_pip);
        btnMiniPlayer.setOnClickListener(v -> onMiniPlayerClicked());
        btnAudioOnly.setOnClickListener(v -> toggleAudioOnly());
        btnQuality.setOnClickListener(v -> showQualityMenu(v));
        btnSpeed.setOnClickListener(v -> showSpeedMenu(v));
        btnFullscreen.setIconResource(R.drawable.tp_phone_close);
        btnFullscreen.setOnClickListener(v -> {
            if (fullscreen) setFullscreen(false);
            if (service != null) service.stopLocalPlayback();
        });
        videoStats.setOnClickListener(v -> showExactVideoStatsToast());

        mobilePlayPause.setOnClickListener(v -> {
            Player player = getActivePlayer();
            if (player == null) return;
            if (player.getPlaybackState() == Player.STATE_ENDED) {
                player.seekToDefaultPosition();
                player.play();
            } else if (player.getPlayWhenReady()) {
                player.pause();
            } else {
                player.play();
            }
            updateMobileControls(player);
        });
        mobileRewind.setOnClickListener(v -> { Player p = getActivePlayer(); if (p != null) p.seekBack(); });
        mobileForward.setOnClickListener(v -> { Player p = getActivePlayer(); if (p != null) p.seekForward(); });
        mobileProgress.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) {
                mobileScrubbing = true;
                bar.getParent().requestDisallowInterceptTouchEvent(true);
            }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                mobileScrubbing = false;
                seekFromMobileProgress(bar.getProgress());
            }
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && !mobileScrubbing) seekFromMobileProgress(progress);
            }
        });
        mobilePrev.setOnClickListener(v -> btnPrev.performClick());
        mobileNext.setOnClickListener(v -> btnNext.performClick());
        mobileControls.findViewById(R.id.tp_phone_cc).setOnClickListener(v -> showSubtitleDialog());
        mobileControls.findViewById(R.id.tp_phone_dismiss).setOnClickListener(v -> {
            if (fullscreen) setFullscreen(false);
            else btnFullscreen.performClick();
        });
        mobileControls.findViewById(R.id.tp_player_options).setOnClickListener(this::showPlayerOptions);
        mobileControls.findViewById(R.id.tp_player_fullscreen)
                .setOnClickListener(v -> setFullscreen(!fullscreen));
        mobileDownloadButton.setOnClickListener(v -> {
            ExtractedVideo item = service != null ? service.getCurrentVideo() : null;
            if (item != null) showDownloadChoices(item);
        });
        playerOverlayTopBar.setVisibility(View.GONE);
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
            ++playlistGeneration;
            playlistPending = false;
            activePlaylistVideos = null;
            activePlaylistTitle = null;
            activeLocalPlaylistId = null;
            activeRemotePlaylist = null;
            refreshList();
        });
        findViewById(R.id.btn_playlist_play_all).setOnClickListener(v -> {
            if (activePlaylistVideos == null || activePlaylistVideos.isEmpty()) return;
            if (isConnectedToCarReceiver()) {
                CarRemoteClient.HostPort hp = getSavedCarHostPort();
                if (hp != null) {
                    String carName = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                            .getString(KEY_CAR_NAME, hp.host);
                    sendPlayToCar(hp, activePlaylistVideos.get(0).url, true);
                    int limit = Math.min(16, activePlaylistVideos.size());
                    for (int i = 1; i < limit; i++) {
                        CarRemoteClient.sendQueue(hp.host, hp.port, activePlaylistVideos.get(i),
                                new CarRemoteClient.Callback<>() {
                                    @Override public void onSuccess(@NonNull Boolean r) {}
                                    @Override public void onError(@NonNull String msg) {}
                                });
                    }
                    Toast.makeText(this, "Playing playlist on " + carName, Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            if (service == null) return;
            service.playPlaylist(activePlaylistVideos);
            TabLayout.Tab upNext = tabs.getTabAt(TAB_RESULTS);
            if (upNext != null) upNext.select();
        });
    }

    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (queueDockView != null) {
                    closeQueueDock();
                    btnPlayerQueue.requestFocus();
                    return;
                }
                if (commentsDialog != null && commentsDialog.isDocked()) {
                    closeVideoComments();
                    if (btnComments != null) btnComments.requestFocus();
                    return;
                }
                if (isVoiceListening) {
                    stopInAppSpeechRecognizer(true);
                    if (btnVoiceSearch != null) btnVoiceSearch.requestFocus();
                    return;
                }
                if (fullscreen) {
                    setFullscreen(false);
                    return;
                }
                if (service != null && !service.isAudioOnly() && !service.isFloatingMiniPlayerActive()
                        && (service.getCurrentVideo() != null || service.getPendingUrl() != null)) {
                    service.stopLocalPlayback();
                    refreshUi();
                    return;
                }
                if (selectedTab == TAB_PLAYLISTS && activePlaylistVideos != null) {
                    findViewById(R.id.btn_playlist_back).performClick();
                    return;
                }
                if (selectedTab != TAB_HOME) {
                    TabLayout.Tab home = tabs.getTabAt(TAB_HOME);
                    if (home != null) home.select();
                    return;
                }
                finish();
            }
        });
    }

    private void startVoiceSearch() {
        hideKeyboard();
        if (isVoiceListening) {
            finishActiveVoiceSearch();
            return;
        }
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) {
                startInAppSpeechRecognizer();
            } else {
                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
            }
            return;
        }
        launchExternalVoiceIntent();
    }

    @NonNull
    private String getSavedVoiceLang() {
        return getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                .getString(KEY_VOICE_LANG, DEFAULT_VOICE_LANG);
    }

    @NonNull
    private Intent buildVoiceRecognizerIntent(boolean webSearchModel) {
        String savedTag = getSavedVoiceLang();
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                webSearchModel
                        ? RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH
                        : RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 700L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1000L);
        if (!savedTag.isEmpty()) {
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, savedTag);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, savedTag);
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT,
                    "Speak (" + formatLanguageLabel(savedTag) + ") — hold mic to change");
        } else {
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT,
                    "Speak to search — hold mic to change language");
        }
        return intent;
    }

    @Nullable
    private ComponentName resolveSpeechRecognitionService() {
        List<ResolveInfo> services = getPackageManager().queryIntentServices(
                new Intent(RecognitionService.SERVICE_INTERFACE), 0);
        if (services == null || services.isEmpty()) return null;
        String[] preferredPkgs = {
                "com.google.android.tts",
                "com.google.android.googlequicksearchbox",
                "com.google.android.as"
        };
        for (String pkg : preferredPkgs) {
            for (ResolveInfo ri : services) {
                if (ri.serviceInfo != null && pkg.equals(ri.serviceInfo.packageName)) {
                    return new ComponentName(ri.serviceInfo.packageName, ri.serviceInfo.name);
                }
            }
        }
        ResolveInfo first = services.get(0);
        if (first.serviceInfo != null) {
            return new ComponentName(first.serviceInfo.packageName, first.serviceInfo.name);
        }
        return null;
    }

    private void startInAppSpeechRecognizer() {
        stopInAppSpeechRecognizer(false);
        pausePlaybackForVoiceSearch();

        ComponentName recognitionSvc = resolveSpeechRecognitionService();
        Log.d("TubePocketVoice", "Starting in-app SpeechRecognizer service=" + recognitionSvc);
        SpeechRecognizer recognizer;
        try {
            recognizer = recognitionSvc != null
                    ? SpeechRecognizer.createSpeechRecognizer(this, recognitionSvc)
                    : SpeechRecognizer.createSpeechRecognizer(this);
        } catch (Throwable error) {
            Log.w("TubePocketVoice", "createSpeechRecognizer failed", error);
            launchExternalVoiceIntent();
            return;
        }
        inAppSpeechRecognizer = recognizer;
        isVoiceListening = true;
        VoiceEndpoint endpoint = new VoiceEndpoint(android.os.SystemClock.uptimeMillis());
        voiceEndpoint = endpoint;
        voiceDeadline = () -> checkVoiceDeadline(recognizer, endpoint);
        scheduleVoiceDeadline(endpoint);
        if (btnVoiceStop != null) btnVoiceStop.setEnabled(true);
        if (btnVoiceSearch != null) {
            btnVoiceSearch.setBackgroundColor(ContextCompat.getColor(this, R.color.tp_accent));
            btnVoiceSearch.setColorFilter(0xFFFFFFFF);
        }
        String savedLang = getSavedVoiceLang();
        String langTag = savedLang.isEmpty() ? "" : " (" + formatLanguageLabel(savedLang) + ")";
        searchInput.setHint("Listening" + langTag + "… speak now");
        if (voiceListeningBar != null) {
            voiceListeningBar.setVisibility(View.VISIBLE);
        }
        if (voiceLevelBar != null) {
            voiceLevelBar.setPivotX(0f);
            voiceLevelBar.setScaleX(0.25f);
        }
        if (voiceListeningLabel != null) {
            voiceListeningLabel.setText("Listening" + langTag + "… speak now");
        }

        final boolean[] readyForSpeech = {false};
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                if (!isCurrentVoiceRecognizer(recognizer)) return;
                readyForSpeech[0] = true;
                Log.d("TubePocketVoice", "onReadyForSpeech");
            }

            @Override
            public void onBeginningOfSpeech() {
                if (!isCurrentVoiceRecognizer(recognizer)) return;
                readyForSpeech[0] = true;
                endpoint.speechBegan(android.os.SystemClock.uptimeMillis());
                scheduleVoiceDeadline(endpoint);
            }

            @Override
            public void onRmsChanged(float rmsdB) {
                if (!isCurrentVoiceRecognizer(recognizer) || endpoint.finishing()) return;
                endpoint.level(rmsdB, android.os.SystemClock.uptimeMillis());
                if (voiceLevelBar != null && Float.isFinite(rmsdB)) {
                    float scale = Math.max(0.2f, Math.min(1.0f, (rmsdB + 2f) / 12f));
                    voiceLevelBar.setScaleX(scale);
                }
            }

            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() {
                if (isCurrentVoiceRecognizer(recognizer)) beginVoiceFinalization(recognizer, endpoint, false);
            }
            @Override public void onEvent(int eventType, Bundle params) {}

            @Override
            public void onPartialResults(Bundle partialResults) {
                if (!isCurrentVoiceRecognizer(recognizer)) return;
                String text = firstVoiceResult(partialResults);
                if (text.isEmpty() || text.equals(endpoint.partial())) return;
                endpoint.partial(text, android.os.SystemClock.uptimeMillis());
                if (!endpoint.finishing()) {
                    if (voiceListeningLabel != null) voiceListeningLabel.setText(text);
                    scheduleVoiceDeadline(endpoint);
                }
            }

            @Override
            public void onResults(Bundle results) {
                if (!isCurrentVoiceRecognizer(recognizer)) return;
                String spoken = firstVoiceResult(results);
                completeVoiceSearch(spoken.isEmpty() ? endpoint.partial() : spoken);
            }

            @Override
            public void onError(int error) {
                if (!isCurrentVoiceRecognizer(recognizer)) return;
                Log.w("TubePocketVoice", "onError code=" + error + " ready=" + readyForSpeech[0]);
                if (endpoint.finishing() || error == SpeechRecognizer.ERROR_NO_MATCH
                        || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    completeVoiceSearch(endpoint.partial());
                    return;
                }
                boolean useExternal = error != SpeechRecognizer.ERROR_CLIENT
                        && (!readyForSpeech[0] || error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS);
                stopInAppSpeechRecognizer(!useExternal);
                if (useExternal) {
                    launchExternalVoiceIntent();
                } else if (error != SpeechRecognizer.ERROR_CLIENT
                        && error != SpeechRecognizer.ERROR_NO_MATCH
                        && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    Toast.makeText(MainActivity.this,
                            "Voice search error (" + error + ")", Toast.LENGTH_SHORT).show();
                }
            }
        });

        try {
            recognizer.startListening(buildVoiceRecognizerIntent(true));
        } catch (Throwable error) {
            Log.w("TubePocketVoice", "startListening failed", error);
            if (!isCurrentVoiceRecognizer(recognizer)) return;
            stopInAppSpeechRecognizer(false);
            launchExternalVoiceIntent();
        }
    }

    private void scheduleVoiceDeadline(@NonNull VoiceEndpoint endpoint) {
        Runnable task = voiceDeadline;
        if (task == null || voiceEndpoint != endpoint) return;
        uiHandler.removeCallbacks(task);
        uiHandler.postAtTime(task, endpoint.deadline());
    }

    private void checkVoiceDeadline(@NonNull SpeechRecognizer recognizer, @NonNull VoiceEndpoint endpoint) {
        if (!isCurrentVoiceRecognizer(recognizer) || voiceEndpoint != endpoint) return;
        if (android.os.SystemClock.uptimeMillis() < endpoint.deadline()) {
            scheduleVoiceDeadline(endpoint);
        } else if (endpoint.finishing()) {
            completeVoiceSearch(endpoint.partial());
        } else {
            beginVoiceFinalization(recognizer, endpoint, true);
        }
    }

    private void finishActiveVoiceSearch() {
        SpeechRecognizer recognizer = inAppSpeechRecognizer;
        VoiceEndpoint endpoint = voiceEndpoint;
        if (recognizer != null && endpoint != null) beginVoiceFinalization(recognizer, endpoint, true);
    }

    private void beginVoiceFinalization(@NonNull SpeechRecognizer recognizer, @NonNull VoiceEndpoint endpoint,
            boolean requestStop) {
        if (!endpoint.finish(android.os.SystemClock.uptimeMillis())) return;
        Log.d("TubePocketVoice", requestStop ? "Ending in-app mic capture" : "Speech provider ended capture");
        if (voiceListeningLabel != null) voiceListeningLabel.setText(R.string.tp_voice_finishing);
        if (searchInput != null) searchInput.setHint(R.string.tp_voice_finishing);
        if (voiceLevelBar != null) voiceLevelBar.setScaleX(0.2f);
        if (btnVoiceStop != null) btnVoiceStop.setEnabled(false);
        scheduleVoiceDeadline(endpoint);
        if (requestStop) {
            try { recognizer.stopListening(); }
            catch (RuntimeException ignored) {
                if (isCurrentVoiceRecognizer(recognizer)) completeVoiceSearch(endpoint.partial());
            }
        }
    }

    private String firstVoiceResult(@Nullable Bundle result) {
        ArrayList<String> matches = result == null ? null
                : result.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return matches == null || matches.isEmpty() || matches.get(0) == null
                ? "" : matches.get(0).trim();
    }

    private void completeVoiceSearch(@NonNull String spoken) {
        stopInAppSpeechRecognizer(false);
        if (spoken.isEmpty()) {
            Toast.makeText(this, R.string.tp_voice_not_heard, Toast.LENGTH_SHORT).show();
            requestVoicePlaybackResume();
            if (btnVoiceSearch != null) btnVoiceSearch.requestFocus();
            return;
        }
        clearVoicePlaybackPause();
        searchInput.setText(spoken);
        searchInput.setSelection(spoken.length());
        submitSearchOrUrl();
    }

    private void stopInAppSpeechRecognizer(boolean resumeMediaIfPaused) {
        isVoiceListening = false;
        if (voiceDeadline != null) uiHandler.removeCallbacks(voiceDeadline);
        voiceDeadline = null;
        voiceEndpoint = null;
        if (btnVoiceStop != null) btnVoiceStop.setEnabled(true);
        if (voiceListeningBar != null) {
            voiceListeningBar.setVisibility(View.GONE);
        }
        if (btnVoiceSearch != null) {
            btnVoiceSearch.setBackgroundColor(ContextCompat.getColor(this, R.color.tp_surface_elevated));
            btnVoiceSearch.clearColorFilter();
        }
        if (searchInput != null) {
            searchInput.setHint(R.string.search_hint);
        }
        SpeechRecognizer recognizer = inAppSpeechRecognizer;
        inAppSpeechRecognizer = null;
        if (recognizer != null) {
            try {
                recognizer.cancel();
            } catch (Throwable ignored) {
            }
            try {
                recognizer.destroy();
            } catch (Throwable ignored) {
            }
        }
        if (resumeMediaIfPaused) requestVoicePlaybackResume();
    }

    private boolean isCurrentVoiceRecognizer(@NonNull SpeechRecognizer recognizer) {
        return isVoiceListening && inAppSpeechRecognizer == recognizer;
    }

    private void pausePlaybackForVoiceSearch() {
        voiceResumeRequested = false;
        Player voicePlayer = getActivePlayer();
        if (voicePlayer == null) return;
        MediaItem current = voicePlayer.getCurrentMediaItem();
        // Fallback to the external recognizer must keep the pause from the in-app attempt.
        if (current != null && voicePausedPlayer == voicePlayer && voicePausedItem == current
                && !voicePlayer.getPlayWhenReady()) return;
        clearVoicePlaybackPause();
        if (current != null && voicePlayer.getPlayWhenReady()) {
            voicePausedPlayer = voicePlayer;
            voicePausedItem = current;
            voicePlayer.pause();
        }
    }

    private void clearVoicePlaybackPause() {
        voiceResumeRequested = false;
        voicePausedPlayer = null;
        voicePausedItem = null;
    }

    private void requestVoicePlaybackResume() {
        if (voicePausedItem == null) return;
        voiceResumeRequested = true;
        resumeVoicePlaybackIfPossible();
    }

    private void resumeVoicePlaybackIfPossible() {
        if (!voiceResumeRequested || !isActivityResumed || isFinishing() || isDestroyed()
                || service == null) return;
        Player player = getActivePlayer();
        if (player == null) return;
        int state = player.getPlaybackState();
        boolean resume = player == voicePausedPlayer && player.getCurrentMediaItem() == voicePausedItem
                && !player.getPlayWhenReady() && !service.isLoading()
                && (state == Player.STATE_READY || state == Player.STATE_BUFFERING);
        clearVoicePlaybackPause();
        if (resume) player.play();
    }

    private void launchExternalVoiceIntent() {
        Intent intent = buildVoiceRecognizerIntent(true);
        pausePlaybackForVoiceSearch();
        suppressAutoPip = true;
        try {
            voiceSearchLauncher.launch(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            suppressAutoPip = false;
            requestVoicePlaybackResume();
            Toast.makeText(this, "Voice search is not available on this device.", Toast.LENGTH_LONG).show();
        }
    }

    private void showVoiceLanguageDialog(boolean startListeningAfterPick) {
        List<String[]> allLanguages = buildAllVoiceLanguages();
        String currentTag = getSavedVoiceLang();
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
        int textPad = Math.round(10 * density);
        int surfaceBg = ContextCompat.getColor(this, R.color.tp_surface);
        int inputBg = ContextCompat.getColor(this, R.color.tp_surface_elevated);
        int primaryText = ContextCompat.getColor(this, R.color.tp_text_primary);
        int secondaryText = ContextCompat.getColor(this, R.color.tp_text_secondary);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundColor(surfaceBg);
        container.setPadding(pad, pad / 2, pad, pad / 2);

        EditText filterInput = new EditText(this);
        filterInput.setHint(filterHint);
        filterInput.setTextColor(primaryText);
        filterInput.setHintTextColor(secondaryText);
        filterInput.setBackgroundColor(inputBg);
        filterInput.setPadding(textPad, textPad, textPad, textPad);
        filterInput.setSingleLine(true);
        filterInput.setInputType(InputType.TYPE_CLASS_TEXT);
        container.addView(filterInput);

        ListView listView = new ListView(this);
        listView.setBackgroundColor(surfaceBg);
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
                displayRows) {
            @NonNull
            @Override
            public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                View row = super.getView(position, convertView, parent);
                TextView tv = row.findViewById(android.R.id.text1);
                if (tv != null) {
                    tv.setTextColor(primaryText);
                }
                return row;
            }
        };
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
                .setNegativeButton(R.string.tp_cancel, null)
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
        String savedTag = getSavedVoiceLang();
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
                "vi-VN", Locale.getDefault().toLanguageTag(),
                "en-US", "zh-CN", "ja-JP", "ko-KR",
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
        final int generation = ++searchGeneration;
        searchPending = false;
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
        searchFailed = false;
        searchPending = true;
        searchResults.clear();
        TabLayout.Tab resultsTab = tabs.getTabAt(TAB_SEARCH);
        if (resultsTab != null) {
            resultsTab.select();
        }
        selectedTab = TAB_SEARCH;
        refreshList();
        videoList.scrollToPosition(0);

        YouTubeRepository.search(text, new YouTubeRepository.Callback<>() {
            @Override
            public void onSuccess(@NonNull List<VideoItem> result) {
                if (generation != searchGeneration || isDestroyed()) return;
                searchPending = false;
                searchResults.clear();
                searchResults.addAll(result);
                refreshList();
            }

            @Override
            public void onError(@NonNull Throwable error) {
                if (generation != searchGeneration || isDestroyed()) return;
                searchPending = false;
                searchFailed = true;
                refreshList();
            }
        });
    }

    private boolean isKnownShort(@NonNull VideoItem item) {
        if (item.url.contains("/shorts/")) return true;
        String id = item.extractVideoId();
        if (id == null) return false;
        for (VideoItem shortItem : shortVideos) {
            if (id.equals(shortItem.extractVideoId())) return true;
        }
        return false;
    }

    private void openShortViewer(@NonNull VideoItem item) {
        resetShortFeed();
        if (shortsViewer.begin(item, shortVideos) == null) return;
        pendingLaunchUrl = null;
        pendingShortcutId = null;
        pendingShortUrl = shortsViewer.current();
        // Enter the dedicated portrait viewport before the first frame arrives.
        setFullscreen(true);
        if (pendingShortUrl != null) launchShortClip(pendingShortUrl);
    }

    private boolean isFullShortView() {
        return fullscreen && shortsViewer.isActive();
    }

    private void updateVideoFraming() {
        mainPlayerView.setResizeMode(isFullShortView() && !isInPictureInPictureMode()
                ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                : AspectRatioFrameLayout.RESIZE_MODE_FIT);
    }

    private boolean activateShortsMode() {
        if (shortsViewer.isActive()) return true;
        if (service == null || service.isLoading() || service.isAudioOnly()
                || isConnectedToCarReceiver()) return false;
        ExtractedVideo video = service.getCurrentVideo();
        if (video == null || !isKnownShort(video.item)) return false;
        ArrayList<VideoItem> available = new ArrayList<>(shortVideos);
        for (VideoItem item : video.relatedVideos) {
            if (item.url.contains("/shorts/")) available.add(item);
        }
        if (shortsViewer.begin(video.item, available) == null) return false;
        service.setShortClipMode(true);
        return true;
    }

    private void resetShortFeed() {
        shortFeedGeneration++;
        shortFeedCursor = null;
        consumedShortPages.clear();
        nextShortRequested = false;
        shortFeedLoading = false;
        shortFeedExhausted = false;
        shortFeedNeedsRetry = false;
        emptyShortPages = 0;
    }

    private void loadMoreShorts(boolean userRequested) {
        if (!isActivityResumed || !fullscreen || !shortsViewer.isActive() || shortFeedLoading || shortFeedExhausted
                || isFinishing() || isDestroyed()) return;
        if (!userRequested && (shortFeedNeedsRetry || shortsViewer.index() < shortsViewer.size() - 4
                || service == null || getActivePlayer() == null || !getActivePlayer().isPlaying()
                || !service.maySpeculateOnNetwork())) return;
        final PublicShortsFeed.Page requestedCursor = shortFeedCursor;
        final String currentUrl = shortsViewer.current();
        final String seedId = currentUrl == null ? null : VideoItem.extractVideoId(currentUrl);
        if (seedId == null) return;
        final int generation = shortFeedGeneration;
        shortFeedLoading = true;
        shortFeedNeedsRetry = false;
        PublicShortsFeed.fetch(seedId, requestedCursor, new YouTubeAccountApi.Callback<>() {
            @Override public void onSuccess(@NonNull PublicShortsFeed.Page page) {
                if (generation != shortFeedGeneration || isDestroyed()) return;
                shortFeedLoading = false;
                shortFeedCursor = page;
                shortFeedExhausted = page.token == null || !consumedShortPages.add(page.token);
                int sizeBefore = shortsViewer.size();
                shortsViewer.append(page.items);
                int added = shortsViewer.size() - sizeBefore;
                android.util.Log.d("TPShorts", "Shorts feed appended " + added + " clips; hasNext="
                        + !shortFeedExhausted);
                emptyShortPages = added == 0 ? emptyShortPages + 1 : 0;
                if (emptyShortPages >= 3) shortFeedNeedsRetry = true;
                if (nextShortRequested) {
                    if (shortsViewer.canMove(1)) {
                        stepShorts(1);
                        return;
                    }
                    if (shortFeedExhausted || shortFeedNeedsRetry) {
                        nextShortRequested = false;
                        showGestureBadge(getString(shortFeedExhausted
                                ? R.string.tp_shorts_end : R.string.tp_shorts_retry), true);
                    } else {
                        loadMoreShorts(true);
                    }
                }
                updateMobileControls(getActivePlayer());
            }

            @Override public void onError(@NonNull Throwable error) {
                if (generation != shortFeedGeneration || isDestroyed()) return;
                shortFeedLoading = false;
                shortFeedNeedsRetry = true;
                if (nextShortRequested) {
                    nextShortRequested = false;
                    showGestureBadge(getString(R.string.tp_shorts_retry), true);
                }
                android.util.Log.w("TPShorts", "Could not extend Shorts feed");
            }
        });
    }

    private void launchShortClip(@NonNull String url) {
        clearVoicePlaybackPause();
        pendingShortUrl = url;
        if (service != null) {
            service.playShortClip(url);
            pendingShortUrl = null;
        }
    }

    private boolean stepShorts(int direction) {
        if (!fullscreen || !shortsViewer.isActive()) return false;
        String url = shortsViewer.move(direction);
        nextShortRequested = false;
        if (url == null) {
            if (direction > 0) {
                if (shortFeedNeedsRetry) emptyShortPages = 0;
                loadMoreShorts(true);
                nextShortRequested = shortFeedLoading;
            }
            int hint = direction < 0 ? R.string.tp_shorts_start
                    : nextShortRequested ? R.string.tp_shorts_loading : R.string.tp_shorts_end;
            showGestureBadge(getString(hint), true);
            return true;
        }
        launchShortClip(url);
        showGestureBadge(getString(R.string.tp_shorts_position, shortsViewer.index() + 1, shortsViewer.size()), true);
        return true;
    }

    private void playUrl(@NonNull String url) {
        playUrl(url, false);
    }

    private void playUrl(@NonNull String url, boolean fromQueue) {
        if (url.isEmpty()) return;
        if (isConnectedToCarReceiver()) {
            CarRemoteClient.HostPort hp = getSavedCarHostPort();
            if (hp != null) {
                String carName = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                        .getString(KEY_CAR_NAME, hp.host);
                String[] options = {
                        "Play on " + carName,
                        "Play here only"
                };
                new AlertDialog.Builder(this)
                        .setTitle(R.string.tp_play_video)
                        .setItems(options, (d, which) -> {
                            if (which == 0) {
                                sendPlayToCar(hp, url, fromQueue);
                            } else {
                                playUrlLocally(url, fromQueue);
                            }
                        })
                        .setNegativeButton(R.string.tp_cancel, null)
                        .show();
                return;
            }
        }
        playUrlLocally(url, fromQueue);
    }

    private void playUrlLocally(@NonNull String url, boolean fromQueue) {
        if (url.isEmpty()) return;
        if (!fromQueue && !isInPictureInPictureMode()) {
            VideoItem item = new VideoItem(url, "", "", null, -1);
            if (isKnownShort(item)) {
                openShortViewer(item);
                return;
            }
        }
        if (isFullShortView()) setFullscreen(false);
        if (mainAppBar != null && !fullscreen && !isInPictureInPictureMode()) {
            mainAppBar.setExpanded(true, true);
        }
        if (service != null) {
            if (fromQueue) service.playQueuedVideo(url);
            else service.loadAndPlay(url);
        } else {
            pendingLaunchUrl = url;
        }
    }

    private void handoffCurrentVideoToReceiver() {
        CarRemoteClient.HostPort hp = getSavedCarHostPort();
        if (!isConnectedToCarReceiver() || hp == null || service == null) return;
        ExtractedVideo cur = service.getCurrentVideo();
        if (cur == null) {
            Toast.makeText(this, "No local video playing to send.", Toast.LENGTH_SHORT).show();
            return;
        }
        Player p = service.getPlayer();
        long posMs = p != null ? Math.max(0L, p.getCurrentPosition()) : 0L;
        boolean playing = p != null && p.isPlaying();
        boolean audioOnly = service.isAudioOnly();
        boolean repeatOne = service.isRepeatOne();
        float speed = service.getPlaybackSpeed();
        String carName = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                .getString(KEY_CAR_NAME, hp.host);

        CarRemoteClient.sendPlayWithState(
                hp.host,
                hp.port,
                cur.item.url,
                posMs,
                playing,
                audioOnly,
                repeatOne,
                speed,
                new CarRemoteClient.Callback<>() {
                    @Override
                    public void onSuccess(@NonNull Boolean result) {
                        if (service != null) {
                            service.stopLocalPlayback();
                        }
                        if (remoteStateBadge != null) {
                            remoteStateBadge.setText("Syncing…");
                        }
                        refreshUi();
                        uiHandler.postDelayed(MainActivity.this::pollRemoteStatusOnce, 400L);
                        uiHandler.postDelayed(MainActivity.this::pollRemoteStatusOnce, 1400L);
                        Toast.makeText(
                                MainActivity.this,
                                "Continued on " + carName + " at " + formatTimeMs(posMs),
                                Toast.LENGTH_SHORT).show();
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        Toast.makeText(MainActivity.this, "Handoff error: " + message, Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void onMiniPlayerClicked() {
        if (service == null || service.getCurrentVideo() == null) return;
        if (Settings.canDrawOverlays(this)) {
            launchFloatingMiniPlayer();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.tp_floating_title)
                .setMessage(R.string.tp_floating_explanation)
                .setPositiveButton(R.string.tp_enable_floating, (d, w) -> {
                    Intent intent = new Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                    overlaySettingsLauncher.launch(intent);
                })
                .setNegativeButton(R.string.tp_use_system_pip, (d, w) -> enterSystemPip())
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
        if (next) {
            maybePromptBatteryOptimizationForAudio();
        }
    }

    private boolean isIgnoringBatteryOptimizations() {
        PowerManager pm = getSystemService(PowerManager.class);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    @SuppressLint("BatteryLife")
    private void requestIgnoreBatteryOptimizations() {
        try {
            startActivity(new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable ignored) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable err) {
                Toast.makeText(this, "Open Android Battery settings for TubePocket", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void maybePromptBatteryOptimizationForAudio() {
        if (isIgnoringBatteryOptimizations()) return;
        SharedPreferences prefs = getSharedPreferences(PREFS_UI, MODE_PRIVATE);
        if (prefs.getBoolean(KEY_BATTERY_OPT_PROMPTED, false)) return;
        prefs.edit().putBoolean(KEY_BATTERY_OPT_PROMPTED, true).apply();
        new AlertDialog.Builder(this)
                .setTitle(R.string.tp_background_title)
                .setMessage(R.string.tp_background_explanation)
                .setPositiveButton(R.string.tp_allow, (d, w) -> requestIgnoreBatteryOptimizations())
                .setNegativeButton(R.string.tp_later, null)
                .show();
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
                .setTitle(R.string.tp_audio_dub)
                .setItems(labels, (d, which) -> {
                    if (service != null) {
                        service.setAudioTrackIndex(which);
                    }
                })
                .setNegativeButton(R.string.tp_cancel, null)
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
                .setTitle(R.string.tp_title_translation)
                .setItems(labels, (d, which) -> {
                    if (which < 0 || which >= codes.length) return;
                    String chosen = codes[which];
                    if ("__other__".equals(chosen)) {
                        showTitleTranslateOtherLanguageDialog();
                    } else {
                        applyTitleTranslationLang(chosen);
                    }
                })
                .setNegativeButton(R.string.tp_cancel, null)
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
            btnTitleTranslate.setText(R.string.tp_title_translation_off);
            btnTitleTranslate.setTextColor(ContextCompat.getColor(this, R.color.tp_text_secondary));
        } else {
            btnTitleTranslate.setText("Title: " + titleTranslateLangCode.toUpperCase(Locale.ROOT));
            btnTitleTranslate.setTextColor(0xFFFF5252);
        }
    }

    private boolean isAutoStartHostEnabled() {
        return getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                .getBoolean(KEY_AUTO_START_HOST, false);
    }

    private void setAutoStartHostEnabled(boolean enabled) {
        getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_AUTO_START_HOST, enabled)
                .apply();
    }

    private boolean isConnectedToCarReceiver() {
        return (service == null || !service.isCarReceiverActive()) && getSavedCarHostPort() != null;
    }

    private void setupRemotePanelActions() {
        if (btnHandoffToReceiver != null) {
            btnHandoffToReceiver.setOnClickListener(v -> handoffCurrentVideoToReceiver());
        }
        if (btnRemoteDisconnect != null) {
            btnRemoteDisconnect.setOnClickListener(v -> {
                clearSavedCarTarget();
                Toast.makeText(this, "Disconnected from Receiver", Toast.LENGTH_SHORT).show();
            });
        }
        if (btnRemotePrev != null) btnRemotePrev.setOnClickListener(v -> sendRemoteCmd("prev"));
        if (btnRemoteBack != null) btnRemoteBack.setOnClickListener(v -> sendRemoteCmd("seek_back"));
        if (btnRemotePlayPause != null) btnRemotePlayPause.setOnClickListener(v -> sendRemoteCmd("play_pause"));
        if (btnRemoteFwd != null) btnRemoteFwd.setOnClickListener(v -> sendRemoteCmd("seek_fwd"));
        if (btnRemoteNext != null) btnRemoteNext.setOnClickListener(v -> sendRemoteCmd("next"));
        if (btnRemoteQuality != null) btnRemoteQuality.setOnClickListener(this::showRemoteQualityMenu);
        if (btnRemoteSpeed != null) btnRemoteSpeed.setOnClickListener(this::showRemoteSpeedMenu);
        if (btnRemoteDub != null) btnRemoteDub.setOnClickListener(v -> showRemoteDubDialog());
        if (btnRemoteCc != null) btnRemoteCc.setOnClickListener(v -> showRemoteSubtitleDialog());
        if (btnRemoteLoop != null) btnRemoteLoop.setOnClickListener(v -> sendRemoteCmd("repeat"));
        if (btnRemoteAudio != null) btnRemoteAudio.setOnClickListener(v -> sendRemoteCmd("audio_only"));
        if (btnRemoteMini != null) btnRemoteMini.setOnClickListener(v -> sendRemoteCmd("mini_player"));
        if (btnRemoteFullscreen != null) btnRemoteFullscreen.setOnClickListener(v -> sendRemoteCmd("fullscreen"));
        if (remoteSeekBar != null) {
            remoteSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser || lastRemoteStatus == null || lastRemoteStatus.durationMs <= 0L) return;
                    long previewMs = Math.round(lastRemoteStatus.durationMs * (progress / 1000.0));
                    remoteDisplayPosMs = previewMs;
                    remoteTimePos.setText(formatTimeMs(previewMs));
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                    isRemoteSeeking = true;
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    isRemoteSeeking = false;
                    CarRemoteClient.HostPort hp = getSavedCarHostPort();
                    if (hp == null || lastRemoteStatus == null || lastRemoteStatus.durationMs <= 0L) return;
                    long targetMs = Math.round(lastRemoteStatus.durationMs * (seekBar.getProgress() / 1000.0));
                    remoteDisplayPosMs = targetMs;
                    CarRemoteClient.sendSeek(hp.host, hp.port, targetMs, new CarRemoteClient.Callback<>() {
                        @Override public void onSuccess(@NonNull CarRemoteClient.StatusInfo info) { applyRemoteStatus(info); }
                        @Override public void onError(@NonNull String msg) {
                            Toast.makeText(MainActivity.this, "Receiver: " + msg, Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            });
        }
        if (remoteVolumeBar != null) {
            remoteVolumeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser && remoteVolLabel != null) {
                        int maxV = seekBar.getMax();
                        remoteVolLabel.setText("Vol " + progress + "/" + maxV);
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                    isRemoteVolSeeking = true;
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    isRemoteVolSeeking = false;
                    CarRemoteClient.HostPort hp = getSavedCarHostPort();
                    if (hp == null) return;
                    CarRemoteClient.sendVolume(hp.host, hp.port, seekBar.getProgress(), new CarRemoteClient.Callback<>() {
                        @Override public void onSuccess(@NonNull CarRemoteClient.StatusInfo info) { applyRemoteStatus(info); }
                        @Override public void onError(@NonNull String msg) {
                            Toast.makeText(MainActivity.this, "Receiver: " + msg, Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            });
        }
    }

    private void sendRemoteCmd(@NonNull String cmd) {
        CarRemoteClient.HostPort hp = getSavedCarHostPort();
        if (hp == null) return;
        CarRemoteClient.sendCommand(hp.host, hp.port, cmd, new CarRemoteClient.Callback<>() {
            @Override
            public void onSuccess(@NonNull CarRemoteClient.StatusInfo info) {
                applyRemoteStatus(info);
            }

            @Override
            public void onError(@NonNull String msg) {
                Toast.makeText(MainActivity.this, "Receiver: " + msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void syncRemotePollingState() {
        if (!isActivityResumed || !isConnectedToCarReceiver()) {
            stopRemoteSyncLoops();
            return;
        }
        if (remoteSyncScheduled) {
            return;
        }
        remoteSyncScheduled = true;
        uiHandler.removeCallbacks(remotePollRunnable);
        uiHandler.removeCallbacks(remoteTickRunnable);
        uiHandler.post(remotePollRunnable);
        if (lastRemoteStatus != null && lastRemoteStatus.isPlaying) {
            uiHandler.postDelayed(remoteTickRunnable, 1000L);
        }
    }

    private void stopRemoteSyncLoops() {
        remoteSyncScheduled = false;
        uiHandler.removeCallbacks(remotePollRunnable);
        uiHandler.removeCallbacks(remoteTickRunnable);
    }

    private void pollRemoteStatusOnce() {
        if (!isActivityResumed || !isConnectedToCarReceiver()) return;
        if (remotePollInFlight) return;
        CarRemoteClient.HostPort hp = getSavedCarHostPort();
        if (hp == null) return;
        remotePollInFlight = true;
        CarRemoteClient.fetchStatus(hp.host, hp.port, new CarRemoteClient.Callback<>() {
            @Override
            public void onSuccess(@NonNull CarRemoteClient.StatusInfo info) {
                remotePollInFlight = false;
                if (!isCurrentRemoteReceiver(hp)) {
                    if (remoteSyncScheduled) uiHandler.post(remotePollRunnable);
                    return;
                }
                applyRemoteStatus(info);
            }

            @Override
            public void onError(@NonNull String message) {
                remotePollInFlight = false;
                if (!isCurrentRemoteReceiver(hp)) {
                    if (remoteSyncScheduled) uiHandler.post(remotePollRunnable);
                    return;
                }
                if (remoteStateBadge != null) {
                    remoteStateBadge.setText("Offline");
                    remoteStateBadge.setTextColor(0xFFFF5252);
                }
                scheduleRemoteStatusPoll(RemotePollPolicy.RETRY_MS);
            }
        });
    }

    private boolean isCurrentRemoteReceiver(@NonNull CarRemoteClient.HostPort requested) {
        CarRemoteClient.HostPort current = getSavedCarHostPort();
        return current != null && current.port == requested.port && current.host.equals(requested.host)
                && isConnectedToCarReceiver();
    }

    private void scheduleRemoteStatusPoll(long delayMs) {
        if (!remoteSyncScheduled || !isActivityResumed || !isConnectedToCarReceiver()) return;
        uiHandler.removeCallbacks(remotePollRunnable);
        uiHandler.postDelayed(remotePollRunnable, delayMs);
    }

    private void applyRemoteStatus(@NonNull CarRemoteClient.StatusInfo info) {
        lastRemoteStatus = info;
        // Command replies refresh UI immediately; the slower idle interval is only for polling.
        scheduleRemoteStatusPoll(RemotePollPolicy.statusDelay(info.isPlaying,
                info.isLoading || info.playbackState == Player.STATE_BUFFERING));
        if (remoteDeviceLabel != null) {
            remoteDeviceLabel.setText("Connected to " + info.device);
        }
        if (remoteTitle != null) {
            remoteTitle.setText(info.playingTitle.isEmpty()
                    ? "Idle on " + info.device + " — tap any video to play"
                    : info.playingTitle);
        }
        if (remoteMeta != null) {
            StringBuilder meta = new StringBuilder();
            meta.append(info.playingUploader.isEmpty() ? info.device : info.playingUploader);
            if (info.queueSize > 0) meta.append(" • Queue: ").append(info.queueSize);
            remoteMeta.setText(meta.toString());
        }
        if (remoteQualityBadge != null) {
            String badgeTxt = info.audioOnly ? "Audio Only" : info.qualityLabel;
            if (!badgeTxt.isEmpty()) {
                remoteQualityBadge.setText(badgeTxt);
                remoteQualityBadge.setVisibility(View.VISIBLE);
            } else {
                remoteQualityBadge.setVisibility(View.GONE);
            }
        }
        if (remoteStats != null) {
            if (!info.videoStatsText.isEmpty()) {
                remoteStats.setText(info.videoStatsText);
                remoteStats.setVisibility(View.VISIBLE);
            } else {
                remoteStats.setVisibility(View.GONE);
            }
        }
        if (remoteStateBadge != null) {
            String stateTxt;
            int badgeColor;
            if (info.isLoading) {
                stateTxt = "Loading…";
                badgeColor = 0xFFFFB74D;
            } else if (info.playbackState == Player.STATE_BUFFERING) {
                stateTxt = "Buffering…";
                badgeColor = 0xFFFFB74D;
            } else if (info.isPlaying) {
                stateTxt = "Playing";
                badgeColor = 0xFF4ADE80;
            } else if (!info.playingTitle.isEmpty()) {
                stateTxt = "Paused";
                badgeColor = ContextCompat.getColor(this, R.color.tp_text_secondary);
            } else {
                stateTxt = "Idle";
                badgeColor = ContextCompat.getColor(this, R.color.tp_text_secondary);
            }
            remoteStateBadge.setText(stateTxt);
            remoteStateBadge.setTextColor(badgeColor);
        }
        if (btnRemotePlayPause != null) {
            btnRemotePlayPause.setText(info.isPlaying ? "Pause" : "Play");
        }
        if (btnRemoteQuality != null) {
            String qTxt = info.audioOnly ? "Audio" : (!info.qualityLabel.isEmpty() ? info.qualityLabel : "HD");
            btnRemoteQuality.setText(qTxt);
        }
        if (btnRemoteSpeed != null) {
            btnRemoteSpeed.setText(formatSpeedLabel(info.speed));
            btnRemoteSpeed.setTextColor(Math.abs(info.speed - 1.0f) < 0.01f ? 0xFFF3F4F6 : 0xFFFF5252);
        }
        if (btnRemoteDub != null) {
            btnRemoteDub.setText("Dub: " + (info.dubLabel.isEmpty() ? "Orig" : info.dubLabel));
            btnRemoteDub.setTextColor(info.dubIsOriginal ? 0xFFF3F4F6 : 0xFFFF5252);
        }
        if (btnRemoteCc != null) {
            String ccTxt = info.subtitlesOn
                    ? "CC: " + (!info.subtitleLangTag.isEmpty()
                            ? info.subtitleLangTag.toUpperCase(Locale.ROOT) : "ON")
                    : "CC";
            btnRemoteCc.setText(ccTxt);
            btnRemoteCc.setTextColor(info.subtitlesOn ? 0xFFFF5252 : 0xFFF3F4F6);
        }
        if (btnRemoteLoop != null) {
            btnRemoteLoop.setText(info.repeatOne ? "Loop ✓" : "Loop");
            btnRemoteLoop.setTextColor(info.repeatOne ? 0xFFFF5252 : 0xFFF3F4F6);
        }
        if (btnRemoteAudio != null) {
            btnRemoteAudio.setText(info.audioOnly ? "Audio ON" : "Audio Only");
            btnRemoteAudio.setTextColor(info.audioOnly ? 0xFFFF5252 : 0xFFF3F4F6);
        }
        if (btnRemoteMini != null) {
            btnRemoteMini.setText(info.isMiniPlayer ? "Exit Mini" : "Mini Player");
            btnRemoteMini.setTextColor(info.isMiniPlayer ? 0xFFFF5252 : 0xFFF3F4F6);
        }
        if (btnRemoteFullscreen != null) {
            btnRemoteFullscreen.setText(info.isFullscreen ? "Exit Full" : "Fullscreen");
            btnRemoteFullscreen.setTextColor(info.isFullscreen ? 0xFFFF5252 : 0xFFF3F4F6);
        }
        if (!isRemoteSeeking) {
            remoteDisplayPosMs = info.positionMs;
            updateRemoteProgressViews(info.positionMs, info.durationMs);
        }
        if (!isRemoteVolSeeking && remoteVolumeBar != null) {
            remoteVolumeBar.setMax(Math.max(1, info.maxVolume));
            remoteVolumeBar.setProgress(Math.min(info.maxVolume, Math.max(0, info.volume)));
            if (remoteVolLabel != null) {
                remoteVolLabel.setText("Vol " + info.volume + "/" + info.maxVolume);
            }
        }
        uiHandler.removeCallbacks(remoteTickRunnable);
        if (isActivityResumed && isConnectedToCarReceiver() && info.isPlaying && !isRemoteSeeking) {
            uiHandler.postDelayed(remoteTickRunnable, 1000L);
        }
    }

    private void showRemoteQualityMenu(@NonNull View anchor) {
        CarRemoteClient.HostPort hp = getSavedCarHostPort();
        if (hp == null || lastRemoteStatus == null || lastRemoteStatus.qualities.isEmpty()) {
            Toast.makeText(this, "No receiver video qualities available yet.", Toast.LENGTH_SHORT).show();
            return;
        }
        PopupMenu menu = new PopupMenu(this, anchor);
        for (int i = 0; i < lastRemoteStatus.qualities.size(); i++) {
            CarRemoteClient.OptionItem opt = lastRemoteStatus.qualities.get(i);
            String title = (!lastRemoteStatus.audioOnly && opt.index == lastRemoteStatus.qualityIndex)
                    ? opt.label + " ✓"
                    : opt.label;
            menu.getMenu().add(0, i, i, title);
        }
        menu.setOnMenuItemClickListener(item -> {
            CarRemoteClient.OptionItem chosen = lastRemoteStatus.qualities.get(item.getItemId());
            CarRemoteClient.sendQuality(hp.host, hp.port, chosen.index, new CarRemoteClient.Callback<>() {
                @Override public void onSuccess(@NonNull CarRemoteClient.StatusInfo info) { applyRemoteStatus(info); }
                @Override public void onError(@NonNull String msg) {
                    Toast.makeText(MainActivity.this, "Receiver: " + msg, Toast.LENGTH_SHORT).show();
                }
            });
            return true;
        });
        menu.show();
    }

    private void showRemoteSpeedMenu(@NonNull View anchor) {
        CarRemoteClient.HostPort hp = getSavedCarHostPort();
        if (hp == null) return;
        float cur = lastRemoteStatus != null ? lastRemoteStatus.speed : 1.0f;
        PopupMenu menu = new PopupMenu(this, anchor);
        for (int i = 0; i < SPEEDS.length; i++) {
            String label = SPEEDS[i] + "x";
            if (Math.abs(SPEEDS[i] - cur) < 0.01f) label += " ✓";
            menu.getMenu().add(0, i, i, label);
        }
        menu.setOnMenuItemClickListener(item -> {
            CarRemoteClient.sendSpeed(hp.host, hp.port, SPEEDS[item.getItemId()], new CarRemoteClient.Callback<>() {
                @Override public void onSuccess(@NonNull CarRemoteClient.StatusInfo info) { applyRemoteStatus(info); }
                @Override public void onError(@NonNull String msg) {
                    Toast.makeText(MainActivity.this, "Receiver: " + msg, Toast.LENGTH_SHORT).show();
                }
            });
            return true;
        });
        menu.show();
    }

    private void showRemoteDubDialog() {
        CarRemoteClient.HostPort hp = getSavedCarHostPort();
        if (hp == null || lastRemoteStatus == null || lastRemoteStatus.dubs.size() <= 1) {
            Toast.makeText(this, "Only original audio track is available on receiver.", Toast.LENGTH_SHORT).show();
            return;
        }
        List<CarRemoteClient.OptionItem> tracks = lastRemoteStatus.dubs;
        String[] labels = new String[tracks.size()];
        for (int i = 0; i < tracks.size(); i++) {
            CarRemoteClient.OptionItem opt = tracks.get(i);
            labels[i] = opt.index == lastRemoteStatus.dubIndex ? opt.label + " ✓" : opt.label;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.tp_receiver_audio_dub)
                .setItems(labels, (d, which) -> {
                    CarRemoteClient.OptionItem chosen = tracks.get(which);
                    CarRemoteClient.sendDub(hp.host, hp.port, chosen.index, new CarRemoteClient.Callback<>() {
                        @Override public void onSuccess(@NonNull CarRemoteClient.StatusInfo info) { applyRemoteStatus(info); }
                        @Override public void onError(@NonNull String msg) {
                            Toast.makeText(MainActivity.this, "Receiver: " + msg, Toast.LENGTH_SHORT).show();
                        }
                    });
                })
                .setNegativeButton(R.string.tp_cancel, null)
                .show();
    }

    private void showRemoteSubtitleDialog() {
        CarRemoteClient.HostPort hp = getSavedCarHostPort();
        if (hp == null || lastRemoteStatus == null) return;
        List<CarRemoteClient.OptionItem> subs = lastRemoteStatus.subtitles;
        if (subs.isEmpty() && !lastRemoteStatus.canAutoTranslateCc) {
            Toast.makeText(this, "No captions available on receiver.", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean ccOn = lastRemoteStatus.subtitlesOn;
        String activeLabel = lastRemoteStatus.subtitleLabel;

        List<String> labels = new ArrayList<>();
        labels.add(ccOn ? "Off" : "Off ✓");
        for (CarRemoteClient.OptionItem opt : subs) {
            boolean selected = ccOn && opt.label.equals(activeLabel);
            labels.add(selected ? opt.label + " ✓" : opt.label);
        }
        int translateIdx = -1;
        if (lastRemoteStatus.canAutoTranslateCc) {
            translateIdx = labels.size();
            labels.add("Auto-Translate to any language…");
        }
        final int finalTranslateIdx = translateIdx;

        new AlertDialog.Builder(this)
                .setTitle(R.string.tp_receiver_captions)
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        CarRemoteClient.sendSubtitleOff(hp.host, hp.port, new CarRemoteClient.Callback<>() {
                            @Override public void onSuccess(@NonNull CarRemoteClient.StatusInfo info) { applyRemoteStatus(info); }
                            @Override public void onError(@NonNull String msg) {
                                Toast.makeText(MainActivity.this, "Receiver: " + msg, Toast.LENGTH_SHORT).show();
                            }
                        });
                    } else if (which == finalTranslateIdx) {
                        String currentCode = getSharedPreferences(PlaybackService.PREFS_UI, MODE_PRIVATE)
                                .getString(PlaybackService.KEY_CC_LANG, "");
                        showSearchableLanguagePicker(
                                "Auto-Translate Receiver Captions",
                                "Filter target language (e.g. Vietnamese, English, Japanese)…",
                                buildAllTranslateLanguages(),
                                currentCode,
                                (tlang, label) -> CarRemoteClient.sendSubtitleTranslate(
                                        hp.host, hp.port, tlang, new CarRemoteClient.Callback<>() {
                                            @Override public void onSuccess(@NonNull CarRemoteClient.StatusInfo info) {
                                                applyRemoteStatus(info);
                                                Toast.makeText(MainActivity.this, "Receiver Captions: " + label, Toast.LENGTH_SHORT).show();
                                            }
                                            @Override public void onError(@NonNull String msg) {
                                                Toast.makeText(MainActivity.this, "Receiver: " + msg, Toast.LENGTH_SHORT).show();
                                            }
                                        }));
                    } else {
                        int trackIdx = which - 1;
                        if (trackIdx >= 0 && trackIdx < subs.size()) {
                            CarRemoteClient.OptionItem chosen = subs.get(trackIdx);
                            CarRemoteClient.sendSubtitleTrack(hp.host, hp.port, chosen.index, new CarRemoteClient.Callback<>() {
                                @Override public void onSuccess(@NonNull CarRemoteClient.StatusInfo info) { applyRemoteStatus(info); }
                                @Override public void onError(@NonNull String msg) {
                                    Toast.makeText(MainActivity.this, "Receiver: " + msg, Toast.LENGTH_SHORT).show();
                                }
                            });
                        }
                    }
                })
                .setNegativeButton(R.string.tp_cancel, null)
                .show();
    }

    private void updateRemoteProgressViews(long posMs, long durMs) {
        if (remoteTimePos != null) remoteTimePos.setText(formatTimeMs(posMs));
        if (remoteTimeDur != null) remoteTimeDur.setText(formatTimeMs(durMs));
        if (remoteSeekBar != null) {
            int progress = durMs > 0L
                    ? (int) Math.min(1000L, Math.max(0L, Math.round(posMs * 1000.0 / durMs)))
                    : 0;
            remoteSeekBar.setProgress(progress);
        }
    }

    @NonNull
    private static String formatTimeMs(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        if (h > 0L) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    @NonNull
    private static String formatSpeedLabel(float speed) {
        if (Math.abs(speed - Math.round(speed)) < 0.01f) {
            return Math.round(speed) + ".0x";
        }
        String s = String.format(Locale.US, "%.2f", speed);
        if (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        return s + "x";
    }

    private void refreshCarModeUi() {
        boolean isHost = service != null && service.isCarReceiverActive();
        int hostPort = service != null ? service.getCarReceiverPort() : -1;
        CarRemoteClient.HostPort clientTarget = isHost ? null : getSavedCarHostPort();
        String savedCarName = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                .getString(KEY_CAR_NAME, "");

        if (btnCarShare != null) {
            if (isHost) {
                btnCarShare.setText(R.string.tp_car_host_active);
                btnCarShare.setTextColor(ContextCompat.getColor(this, R.color.tp_accent));
            } else if (clientTarget != null) {
                btnCarShare.setText(R.string.tp_car_client_active);
                btnCarShare.setTextColor(0xFF4ADE80);
            } else {
                btnCarShare.setText(R.string.tp_car);
                btnCarShare.setTextColor(ContextCompat.getColor(this, R.color.tp_text_secondary));
            }
        }

        boolean hideChrome = fullscreen || isInPictureInPictureMode();
        boolean hasLocalVideo = service != null
                && (service.getCurrentVideo() != null || service.isLoading());

        if (btnHandoffToReceiver != null) {
            if (!hideChrome && clientTarget != null && service != null && service.getCurrentVideo() != null) {
                String labelName = (savedCarName != null && !savedCarName.trim().isEmpty())
                        ? savedCarName.trim() : clientTarget.host;
                btnHandoffToReceiver.setText("Continue on " + labelName);
                btnHandoffToReceiver.setVisibility(View.VISIBLE);
            } else {
                btnHandoffToReceiver.setVisibility(View.GONE);
            }
        }

        if (carStatusBar != null) {
            if (!hideChrome && isHost) {
                String ip = LocalNetworkUtil.getBestLocalIpv4Address();
                String url = (ip != null && hostPort > 0)
                        ? "http://" + ip + ":" + hostPort
                        : "port " + hostPort + " (no Wi-Fi IP)";
                carStatusLabel.setText(getString(R.string.tp_car_host_status, url));
                btnCarBarPrimary.setText("QR");
                btnCarBarPrimary.setOnClickListener(v -> showCarAndShareDialog());
                btnCarBarAction.setText(R.string.tp_stop);
                btnCarBarAction.setOnClickListener(v -> {
                    if (service != null) {
                        service.stopCarReceiver();
                    }
                    refreshCarModeUi();
                });
                carStatusBar.setVisibility(View.VISIBLE);
            } else if (!hideChrome && clientTarget != null && hasLocalVideo) {
                String labelName = (savedCarName != null && !savedCarName.trim().isEmpty())
                        ? savedCarName.trim() : clientTarget.host;
                carStatusLabel.setText("Connected to " + labelName + " (playing locally)");
                btnCarBarPrimary.setText(R.string.tp_send_here);
                btnCarBarPrimary.setOnClickListener(v -> handoffCurrentVideoToReceiver());
                btnCarBarAction.setText(R.string.tp_disconnect);
                btnCarBarAction.setOnClickListener(v -> {
                    clearSavedCarTarget();
                    Toast.makeText(this, "Disconnected from Receiver", Toast.LENGTH_SHORT).show();
                });
                carStatusBar.setVisibility(View.VISIBLE);
            } else {
                carStatusBar.setVisibility(View.GONE);
            }
        }

        if (carRemotePanel != null) {
            if (!hideChrome && clientTarget != null && !hasLocalVideo) {
                String labelName = (savedCarName != null && !savedCarName.trim().isEmpty())
                        ? savedCarName.trim() : clientTarget.host;
                if (lastRemoteStatus == null && remoteDeviceLabel != null) {
                    remoteDeviceLabel.setText("Playing on " + labelName);
                }
                carRemotePanel.setVisibility(View.VISIBLE);
            } else {
                carRemotePanel.setVisibility(View.GONE);
            }
        }

        if (clientTarget == null) {
            lastRemoteStatus = null;
            stopRemoteSyncLoops();
        } else if (isActivityResumed) {
            syncRemotePollingState();
        }
    }

    @Nullable
    private CarRemoteClient.HostPort getSavedCarHostPort() {
        SharedPreferences prefs = getSharedPreferences(PREFS_UI, MODE_PRIVATE);
        String host = prefs.getString(KEY_CAR_HOST, "");
        int port = prefs.getInt(KEY_CAR_PORT, CarReceiverServer.DEFAULT_PORT);
        if (host == null || host.trim().isEmpty()) return null;
        return new CarRemoteClient.HostPort(host.trim(), port);
    }

    private void saveCarTarget(@NonNull String host, int port, @NonNull String name) {
        if (service != null && service.isCarReceiverActive()) {
            service.stopCarReceiver();
        }
        stopRemoteSyncLoops();
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
                .putString(KEY_CAR_HOST, host.trim())
                .putInt(KEY_CAR_PORT, port)
                .putString(KEY_CAR_NAME, name.trim())
                .apply();
        refreshCarModeUi();
    }

    private void clearSavedCarTarget() {
        lastRemoteStatus = null;
        stopRemoteSyncLoops();
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
                .remove(KEY_CAR_HOST)
                .remove(KEY_CAR_PORT)
                .remove(KEY_CAR_NAME)
                .apply();
        refreshCarModeUi();
    }

    private void onVideoLongClickedForCar(@NonNull VideoItem item) {
        CarRemoteClient.HostPort saved = getSavedCarHostPort();
        if (saved == null) {
            showCarAndShareDialog();
            return;
        }
        String carName = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                .getString(KEY_CAR_NAME, saved.host);
        String[] options = {
                "Play on " + carName,
                "Add to " + carName + " queue",
                "TubePocket remote setup…"
        };
        new AlertDialog.Builder(this)
                .setTitle(item.title)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        sendPlayToCar(saved, item.url);
                    } else if (which == 1) {
                        sendQueueToCar(saved, item);
                    } else {
                        showCarAndShareDialog();
                    }
                })
                .setNegativeButton(R.string.tp_cancel, null)
                .show();
    }

    private void sendPlayToCar(@NonNull CarRemoteClient.HostPort hp, @NonNull String url) {
        sendPlayToCar(hp, url, false);
    }

    private void sendPlayToCar(@NonNull CarRemoteClient.HostPort hp, @NonNull String url, boolean fromQueue) {
        String carName = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                .getString(KEY_CAR_NAME, hp.host);
        CarRemoteClient.sendPlay(hp.host, hp.port, url, fromQueue, new CarRemoteClient.Callback<>() {
            @Override
            public void onSuccess(@NonNull Boolean result) {
                if (isCurrentRemoteReceiver(hp) && service != null) {
                    service.stopLocalPlayback();
                }
                if (remoteStateBadge != null) remoteStateBadge.setText("Syncing…");
                refreshUi();
                Toast.makeText(MainActivity.this, "Playing on " + carName + "!", Toast.LENGTH_SHORT).show();
                uiHandler.postDelayed(MainActivity.this::pollRemoteStatusOnce, 500L);
                uiHandler.postDelayed(MainActivity.this::pollRemoteStatusOnce, 1500L);
            }

            @Override
            public void onError(@NonNull String message) {
                Toast.makeText(MainActivity.this, "Receiver error: " + message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void sendQueueToCar(@NonNull CarRemoteClient.HostPort hp, @NonNull VideoItem item) {
        String carName = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
                .getString(KEY_CAR_NAME, hp.host);
        CarRemoteClient.sendQueue(hp.host, hp.port, item, new CarRemoteClient.Callback<>() {
            @Override
            public void onSuccess(@NonNull Boolean result) {
                Toast.makeText(MainActivity.this, "Added to " + carName + " Queue!", Toast.LENGTH_SHORT).show();
                uiHandler.postDelayed(MainActivity.this::pollRemoteStatusOnce, 300L);
            }

            @Override
            public void onError(@NonNull String message) {
                Toast.makeText(MainActivity.this, "Receiver error: " + message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showCarAndShareDialog() {
        int pad = (int) (14 * getResources().getDisplayMetrics().density);
        int inputPad = (int) (10 * getResources().getDisplayMetrics().density);
        int qrPx = (int) (195 * getResources().getDisplayMetrics().density);
        int surfaceColor = ContextCompat.getColor(this, R.color.tp_surface);
        int inputBgColor = ContextCompat.getColor(this, R.color.tp_surface_elevated);
        int primaryText = ContextCompat.getColor(this, R.color.tp_text_primary);
        int secondaryText = ContextCompat.getColor(this, R.color.tp_text_secondary);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(surfaceColor);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(surfaceColor);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        LinearLayout hostSection = new LinearLayout(this);
        hostSection.setOrientation(LinearLayout.VERTICAL);
        LinearLayout connectSection = new LinearLayout(this);
        connectSection.setOrientation(LinearLayout.VERTICAL);

        LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(qrPx, qrPx);
        qrLp.gravity = Gravity.CENTER_HORIZONTAL;
        qrLp.topMargin = pad / 2;

        // The mobile app is primarily a controller. Its receiver/QR setup is secondary.
        hostSection.addView(makeSectionTitle("Use this device as a TubePocket receiver"));
        boolean bundleAvailable = new BundledApks(this).hasAny();
        TextView carHostDesc = makeSubLabel(bundleAvailable
                ? "On the same Wi-Fi, scan to use the browser remote or download either bundled installer."
                : "On the same Wi-Fi, scan to use the browser remote. This build does not include installers.");
        hostSection.addView(carHostDesc);

        MaterialButton btnToggleCarHost = makeDialogButton(getString(R.string.tp_start_host_qr), true);
        ImageView qrCarHost = new ImageView(this);
        qrCarHost.setLayoutParams(qrLp);
        TextView carHostUrlView = makeSubLabel("");
        carHostUrlView.setGravity(Gravity.CENTER_HORIZONTAL);
        hostSection.addView(btnToggleCarHost);
        hostSection.addView(qrCarHost);
        hostSection.addView(carHostUrlView);

        SwitchCompat switchAutoStartHost = new SwitchCompat(this);
        switchAutoStartHost.setText(R.string.tp_auto_start_host);
        switchAutoStartHost.setTextColor(primaryText);
        switchAutoStartHost.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        switchAutoStartHost.setFocusable(true);
        switchAutoStartHost.setChecked(isAutoStartHostEnabled());
        int swPad = (int) (8 * getResources().getDisplayMetrics().density);
        switchAutoStartHost.setPadding(0, swPad, 0, swPad);
        switchAutoStartHost.setOnCheckedChangeListener((buttonView, isChecked) -> {
            setAutoStartHostEnabled(isChecked);
            Toast.makeText(
                    this,
                    isChecked ? "Host will start automatically on launch"
                            : "Host auto-start disabled",
                    Toast.LENGTH_SHORT).show();
        });
        hostSection.addView(switchAutoStartHost);

        MaterialButton btnQuickShare = makeDialogButton("Share a bundled installer", false);
        btnQuickShare.setOnClickListener(v -> ApkShareServer.shareApkViaSystemSheet(this));
        if (new BundledApks(this).hasAny()) hostSection.addView(btnQuickShare);

        Runnable refreshCarHostUi = () -> {
            boolean active = service != null && service.isCarReceiverActive();
            int carPort = service != null ? service.getCarReceiverPort() : -1;
            String ip = LocalNetworkUtil.getBestLocalIpv4Address();
            if (active && carPort > 0) {
                btnToggleCarHost.setText(R.string.tp_stop_host);
                String url = ip != null ? "http://" + ip + ":" + carPort + "/" : "Port " + carPort + " active (no Wi-Fi IP)";
                carHostUrlView.setText(getString(R.string.tp_host_url_hint, url));
                carHostUrlView.setVisibility(View.VISIBLE);
                if (ip != null) {
                    Bitmap bmp = QrBitmapUtil.createQrBitmap(url, qrPx);
                    if (bmp != null) {
                        qrCarHost.setImageBitmap(bmp);
                        qrCarHost.setVisibility(View.VISIBLE);
                    } else {
                        qrCarHost.setVisibility(View.GONE);
                    }
                } else {
                    qrCarHost.setVisibility(View.GONE);
                }
            } else {
                btnToggleCarHost.setText(R.string.tp_start_host_qr);
                qrCarHost.setVisibility(View.GONE);
                carHostUrlView.setVisibility(View.GONE);
            }
            refreshCarModeUi();
        };

        final Set<String> localIpSet = new HashSet<>(LocalNetworkUtil.getAllLocalIpv4Addresses());
        final Set<String> seenTargets = new HashSet<>();
        final LinearLayout discoveredBox = new LinearLayout(this);
        discoveredBox.setOrientation(LinearLayout.VERTICAL);

        btnToggleCarHost.setOnClickListener(v -> {
            if (service == null) return;
            if (service.isCarReceiverActive()) {
                service.stopCarReceiver();
            } else {
                clearSavedCarTarget();
                int p = service.startCarReceiver();
                if (p <= 0) {
                    Toast.makeText(this, "Could not start TubePocket receiver", Toast.LENGTH_SHORT).show();
                } else {
                    for (int i = discoveredBox.getChildCount() - 1; i >= 0; i--) {
                        View child = discoveredBox.getChildAt(i);
                        Object tag = child.getTag();
                        if (tag instanceof String) {
                            String key = (String) tag;
                            for (String localIp : localIpSet) {
                                if (key.equals(localIp + ":" + p)) {
                                    discoveredBox.removeViewAt(i);
                                    seenTargets.remove(key);
                                    break;
                                }
                            }
                        }
                    }
                }
            }
            refreshCarHostUi.run();
        });
        refreshCarHostUi.run();

        connectSection.addView(makeSectionTitle("Connect to a TubePocket device"));
        MaterialButton btnScanReceivers = makeDialogButton("Find TubePocket devices", false);
        TextView scanStatusView = makeSubLabel("Searching this local network for TubePocket devices…");
        connectSection.addView(btnScanReceivers);
        connectSection.addView(scanStatusView);
        connectSection.addView(discoveredBox);

        MaterialButton btnManualAddress = makeDialogButton("Enter device address manually", false);
        LinearLayout manualAddressBox = new LinearLayout(this);
        manualAddressBox.setOrientation(LinearLayout.VERTICAL);
        manualAddressBox.setVisibility(View.GONE);
        connectSection.addView(btnManualAddress);

        EditText carInput = new EditText(this);
        carInput.setHint("Device address (IP:port, advanced)");
        carInput.setTextColor(primaryText);
        carInput.setHintTextColor(secondaryText);
        carInput.setBackgroundColor(inputBgColor);
        carInput.setPadding(inputPad, inputPad, inputPad, inputPad);
        carInput.setSingleLine(true);
        carInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        CarRemoteClient.HostPort savedHp = getSavedCarHostPort();
        if (savedHp != null) {
            carInput.setText(savedHp.host + ":" + savedHp.port);
        }
        manualAddressBox.addView(carInput);

        TextView carConnStatus = makeSubLabel(savedHp != null
                ? "Connected device: " + savedHp.host + ":" + savedHp.port
                : "Tap a discovered TubePocket device above, or use the advanced address.");
        manualAddressBox.addView(carConnStatus);

        MaterialButton btnTestCar = makeDialogButton("Connect", true);
        MaterialButton btnDisconnectCar = makeDialogButton("Disconnect", false);
        btnDisconnectCar.setVisibility(savedHp != null ? View.VISIBLE : View.GONE);
        manualAddressBox.addView(btnTestCar);
        manualAddressBox.addView(btnDisconnectCar);
        connectSection.addView(manualAddressBox);
        btnManualAddress.setOnClickListener(v -> {
            boolean show = manualAddressBox.getVisibility() != View.VISIBLE;
            manualAddressBox.setVisibility(show ? View.VISIBLE : View.GONE);
            btnManualAddress.setText(show ? "Hide manual address" : "Enter device address manually");
        });

        final AlertDialog[] dialogHolder = new AlertDialog[1];

        Runnable connectAndApply = () -> {
            CarRemoteClient.HostPort hp = CarRemoteClient.parseHostPort(
                    carInput.getText().toString(), CarReceiverServer.DEFAULT_PORT);
            if (hp == null) {
                Toast.makeText(this, "Enter a valid device IP:port", Toast.LENGTH_SHORT).show();
                return;
            }
            carConnStatus.setText("Connecting to " + hp.host + ":" + hp.port + "…");
            CarRemoteClient.fetchStatus(hp.host, hp.port, new CarRemoteClient.Callback<>() {
                @Override
                public void onSuccess(@NonNull CarRemoteClient.StatusInfo info) {
                    saveCarTarget(hp.host, hp.port, info.device);
                    applyRemoteStatus(info);
                    btnDisconnectCar.setVisibility(View.VISIBLE);
                    Toast.makeText(MainActivity.this, "Connected to " + info.device, Toast.LENGTH_SHORT).show();
                    if (dialogHolder[0] != null && dialogHolder[0].isShowing()) {
                        dialogHolder[0].dismiss();
                    }
                }

                @Override
                public void onError(@NonNull String message) {
                    carConnStatus.setText("Failed: " + message);
                }
            });
        };

        btnTestCar.setOnClickListener(v -> connectAndApply.run());
        btnDisconnectCar.setOnClickListener(v -> {
            clearSavedCarTarget();
            carInput.setText("");
            carConnStatus.setText("Disconnected from Receiver.");
            btnDisconnectCar.setVisibility(View.GONE);
        });

        NsdManager nsd = (NsdManager) getSystemService(Context.NSD_SERVICE);
        NsdManager.DiscoveryListener[] discoveryHolder = new NsdManager.DiscoveryListener[1];

        Runnable startReceiverScan = () -> {
            if (nsd == null) {
                scanStatusView.setText("Network discovery unavailable on this device.");
                return;
            }
            if (discoveryHolder[0] != null) {
                try {
                    nsd.stopServiceDiscovery(discoveryHolder[0]);
                } catch (Throwable ignored) {
                }
                discoveryHolder[0] = null;
            }
            discoveredBox.removeAllViews();
            seenTargets.clear();
            scanStatusView.setText("Searching this local network for TubePocket devices…");
            try {
                NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
                    @Override public void onDiscoveryStarted(String regType) {}
                    @Override public void onDiscoveryStopped(String serviceType) {}
                    @Override public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                        runOnUiThread(() -> scanStatusView.setText("Scan failed (" + errorCode + ")"));
                    }
                    @Override public void onStopDiscoveryFailed(String serviceType, int errorCode) {}
                    @Override public void onServiceLost(NsdServiceInfo serviceInfo) {}
                    @Override
                    public void onServiceFound(NsdServiceInfo serviceInfo) {
                        if (isFinishing() || isDestroyed()) return;
                        try {
                            nsd.resolveService(serviceInfo, new NsdManager.ResolveListener() {
                                @Override public void onResolveFailed(NsdServiceInfo s, int err) {}
                                @Override
                                public void onServiceResolved(NsdServiceInfo resolved) {
                                    if (resolved.getHost() == null) return;
                                    String ip = resolved.getHost().getHostAddress();
                                    int port = resolved.getPort();
                                    if (ip == null || ip.isEmpty()) return;
                                    int activeCarPort = (service != null && service.isCarReceiverActive())
                                            ? service.getCarReceiverPort() : -1;
                                    if (activeCarPort > 0 && port == activeCarPort && localIpSet.contains(ip)) return;
                                    String key = ip + ":" + port;
                                    String label = resolved.getServiceName();
                                    runOnUiThread(() -> {
                                        if (isFinishing() || isDestroyed()) return;
                                        int livePort = (service != null && service.isCarReceiverActive())
                                                ? service.getCarReceiverPort() : -1;
                                        if (livePort > 0 && port == livePort && localIpSet.contains(ip)) return;
                                        if (!seenTargets.add(key)) return;
                                        scanStatusView.setText("Found " + seenTargets.size() + " receiver(s):");
                                        MaterialButton foundBtn = makeDialogButton("Connect to " + label, false);
                                        foundBtn.setTag(key);
                                        foundBtn.setOnClickListener(v -> {
                                            carInput.setText(key);
                                            connectAndApply.run();
                                        });
                                        discoveredBox.addView(foundBtn);
                                    });
                                }
                            });
                        } catch (Throwable ignored) {
                        }
                    }
                };
                discoveryHolder[0] = listener;
                nsd.discoverServices(CarReceiverServer.NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener);
            } catch (Throwable error) {
                scanStatusView.setText("Scan error: " + error.getMessage());
            }
        };
        btnScanReceivers.setOnClickListener(v -> startReceiverScan.run());
        startReceiverScan.run();

        // Keep the display-oriented TV app host-first, while the mobile app is connect-first.
        boolean isTvDisplayApp = getPackageName().endsWith(".tv");
        if (isTvDisplayApp) {
            root.addView(hostSection);
            root.addView(connectSection);
        } else {
            root.addView(connectSection);
            root.addView(hostSection);
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.tp_car_and_share)
                .setView(scroll)
                .setNegativeButton(R.string.tp_close, null)
                .create();
        dialogHolder[0] = dialog;
        dialog.setOnDismissListener(d -> {
            if (nsd != null && discoveryHolder[0] != null) {
                try {
                    nsd.stopServiceDiscovery(discoveryHolder[0]);
                } catch (Throwable ignored) {
                }
            }
            refreshCarModeUi();
        });
        dialog.show();
    }

    @Nullable
    private CarRemoteClient.HostPort resolveCarInputOrSaved(@Nullable String text) {
        CarRemoteClient.HostPort parsed = CarRemoteClient.parseHostPort(
                text, CarReceiverServer.DEFAULT_PORT);
        return parsed != null ? parsed : getSavedCarHostPort();
    }

    @NonNull
    private TextView makeSectionTitle(@NonNull String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(14f);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setTextColor(ContextCompat.getColor(this, R.color.tp_text_primary));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (12 * getResources().getDisplayMetrics().density);
        tv.setLayoutParams(lp);
        return tv;
    }

    @NonNull
    private TextView makeSubLabel(@NonNull String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12f);
        tv.setTextColor(ContextCompat.getColor(this, R.color.tp_text_secondary));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (4 * getResources().getDisplayMetrics().density);
        tv.setLayoutParams(lp);
        return tv;
    }

    @NonNull
    private MaterialButton makeDialogButton(@NonNull String text, boolean primary) {
        MaterialButton btn = primary
                ? new MaterialButton(this)
                : new MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        btn.setText(text);
        btn.setAllCaps(false);
        if (!primary) {
            btn.setTextColor(ContextCompat.getColor(this, R.color.tp_text_primary));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (6 * getResources().getDisplayMetrics().density);
        btn.setLayoutParams(lp);
        return btn;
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
                .setTitle(R.string.tp_captions_subtitles)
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
                .setNegativeButton(R.string.tp_cancel, null)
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

    @Override
    public boolean dispatchTouchEvent(@NonNull MotionEvent event) {
        if (fullscreen && shortsViewer.isActive() && playerFrame != null) {
            int action = event.getActionMasked();
            float x = event.getRawX();
            float y = event.getRawY();
            if (action == MotionEvent.ACTION_DOWN) {
                shortsViewer.cancelDrag();
                if (touchWithin(playerFrame, x, y) && !touchWithin(mobileProgress, x, y)) {
                    shortsViewer.startDrag(x, y);
                }
            } else if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) {
                shortsViewer.cancelDrag();
            } else if (action == MotionEvent.ACTION_UP) {
                int step = shortsViewer.finishDrag(x, y,
                        getResources().getDisplayMetrics().density * 72f);
                if (step != 0) {
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    return stepShorts(step);
                }
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private static boolean touchWithin(@NonNull View view, float screenX, float screenY) {
        if (!view.isShown()) return false;
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        return screenX >= location[0] && screenX < location[0] + view.getWidth()
                && screenY >= location[1] && screenY < location[1] + view.getHeight();
    }

    private void setupPlayerGestures() {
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
                        if (!fullscreen || isFullShortView()) return false;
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
                        if (fullscreen) fullscreenControlsHidden = !fullscreenControlsHidden;
                        updateMobileControls(getActivePlayer());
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
                        if (scalingActive[0] || shortsViewer.isActive()) return;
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
                if (fullscreen) {
                    if (v.getParent() != null) {
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                }
            } else if (action == MotionEvent.ACTION_POINTER_DOWN && event.getPointerCount() >= 2) {
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                }
            }

            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                }
                if (holdingFastForward[0]) {
                    holdingFastForward[0] = false;
                    if (service != null) {
                        service.setTemporaryFastForward(false);
                    }
                    hideGestureBadgeNow();
                    return true;
                }
            }

            scaleDetector.onTouchEvent(event);
            gestureDetector.onTouchEvent(event);

            return true;
        });
    }

    private float resolveCurrentVideoAspectRatio() {
        Player player = getActivePlayer();
        if (player != null) {
            VideoSize size = player.getVideoSize();
            if (size.width > 0 && size.height > 0) {
                float ratio = (size.width * size.pixelWidthHeightRatio) / (float) size.height;
                if (ratio > 0.1f && ratio < 10f) {
                    return ratio;
                }
            }
        }
        if (service != null) {
            ExtractedVideo video = service.getCurrentVideo();
            if (video != null && !video.videoQualities.isEmpty()) {
                int idx = Math.min(Math.max(0, service.getCurrentQualityIndex()),
                        video.videoQualities.size() - 1);
                ExtractedVideo.QualityOption q = video.videoQualities.get(idx);
                if (q.width > 0 && q.height > 0) {
                    return (float) q.width / (float) q.height;
                }
            }
        }
        return 16f / 9f;
    }

    private int computeNonFullscreenPlayerHeightPx() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        if (service != null && service.isAudioOnly()) {
            return defaultPlayerFrameHeightPx > 0
                    ? defaultPlayerFrameHeightPx
                    : Math.round(220f * dm.density);
        }
        int measuredWidth = playerFrame != null ? playerFrame.getWidth() : 0;
        int width = (measuredWidth > 0 && measuredWidth <= dm.widthPixels)
                ? measuredWidth
                : dm.widthPixels;
        float aspect = resolveCurrentVideoAspectRatio();
        // Size the inline tray to the video, not an arbitrary minimum that adds a black border.
        float pageShare = dm.widthPixels > dm.heightPixels ? 0.62f : 0.56f;
        return PlayerBounds.inlineHeight(width, Math.round(dm.heightPixels * pageShare), aspect);
    }

    private void updateNonFullscreenPlayerHeight() {
        if (fullscreen || isInPictureInPictureMode() || playerFrame == null) {
            return;
        }
        int targetHeight = computeNonFullscreenPlayerHeightPx();
        ViewGroup.LayoutParams lp = playerFrame.getLayoutParams();
        if (lp != null && lp.height != targetHeight) {
            lp.height = targetHeight;
            playerFrame.setLayoutParams(lp);
        }
        if (playerCommentsDock != null && playerCommentsDock.getVisibility() == View.VISIBLE) {
            ViewGroup.LayoutParams dockParams = playerCommentsDock.getLayoutParams();
            if (dockParams.height != targetHeight) {
                dockParams.height = targetHeight;
                playerCommentsDock.setLayoutParams(dockParams);
            }
        }
    }

    private void setFullscreen(boolean enable) {
        if (enable) {
            boolean shortMode = activateShortsMode();
            portraitFullscreen = shortMode || resolveCurrentVideoAspectRatio() < 0.95f;
            programmaticLandscapeExit = false;
            // Apply our UI before requesting rotation so callbacks see the new mode.
            applyFullscreenUi(true);
            setRequestedOrientation(portraitFullscreen
                    ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            if (shortMode) {
                showGestureBadge(getString(R.string.tp_shorts_swipe_hint), true);
            }
        } else {
            boolean wasShort = shortsViewer.isActive();
            shortsViewer.clear();
            resetShortFeed();
            pendingShortUrl = null;
            if (service != null) service.setShortClipMode(false);
            if (wasShort) hideGestureBadgeNow();
            programmaticLandscapeExit = wasShort || getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE;
            applyFullscreenUi(false);
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            refreshUi();
        }
    }

    private void applyFullscreenUi(boolean enable) {
        if (enable) {
            closeVideoComments();
            closeQueueDock();
        }
        android.widget.ImageButton fullToggle = mobileControls.findViewById(R.id.tp_player_fullscreen);
        fullToggle.setImageResource(enable ? R.drawable.tp_phone_exit : R.drawable.tp_phone_full);
        fullToggle.setContentDescription(getString(enable ? R.string.tp_exit_full_screen : R.string.tp_full_screen));
        mobileControls.findViewById(R.id.tp_phone_dismiss).setContentDescription(
                getString(enable ? R.string.tp_exit_full_screen : R.string.tp_phone_close_video));
        fullscreen = enable;
        fullscreenControlsHidden = false;
        if (!enable) {
            portraitFullscreen = false;
        }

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
        }
        updateVideoFraming();

        int nonPlayerVis = enable ? View.GONE : View.VISIBLE;
        topHeaderContainer.setVisibility(nonPlayerVis);
        clipboardBanner.setVisibility(!enable && clipboardUrl != null ? View.VISIBLE : View.GONE);
        playerMetaContainer.setVisibility(nonPlayerVis);
        tabsContainer.setVisibility(nonPlayerVis);
        if (browseHeading != null) browseHeading.setVisibility(nonPlayerVis);
        dividerLine.setVisibility(nonPlayerVis);
        if (enable) {
            playlistHeaderBar.setVisibility(View.GONE);
            if (queueHeaderBar != null) queueHeaderBar.setVisibility(View.GONE);
        }
        listContainer.setVisibility(nonPlayerVis);
        updateAppBarForFullOverlay(enable);

        updateMobileControls(getActivePlayer());
        refreshCarModeUi();
        ViewCompat.requestApplyInsets(findViewById(R.id.main_root));
    }

    private void updatePipLayout(boolean inPip) {
        int vis = inPip ? View.GONE : View.VISIBLE;
        topHeaderContainer.setVisibility(vis);
        clipboardBanner.setVisibility(!inPip && clipboardUrl != null ? View.VISIBLE : View.GONE);
        playerMetaContainer.setVisibility(vis);
        tabsContainer.setVisibility(vis);
        if (browseHeading != null) browseHeading.setVisibility(vis);
        dividerLine.setVisibility(vis);
        if (inPip) {
            playlistHeaderBar.setVisibility(View.GONE);
            if (queueHeaderBar != null) queueHeaderBar.setVisibility(View.GONE);
            playerOverlayTopBar.setVisibility(View.GONE);
            hideGestureBadgeNow();
        }
        listContainer.setVisibility(vis);
        updateAppBarForFullOverlay(inPip);
        updateVideoFraming();

        if (inPip) {
            mobileControls.setVisibility(View.GONE);
            uiHandler.removeCallbacks(mobileProgressTick);
        } else {
            fullscreenControlsHidden = false;
            updateMobileControls(getActivePlayer());
        }
        refreshCarModeUi();
        ViewCompat.requestApplyInsets(findViewById(R.id.main_root));
    }

    private void updateAppBarForFullOverlay(boolean fullOverlay) {
        if (mainAppBar != null) {
            mainAppBar.setExpanded(true, false);
            ViewGroup.LayoutParams appBarParams = mainAppBar.getLayoutParams();
            if (appBarParams != null) {
                appBarParams.height = fullOverlay
                        ? ViewGroup.LayoutParams.MATCH_PARENT
                        : ViewGroup.LayoutParams.WRAP_CONTENT;
                mainAppBar.setLayoutParams(appBarParams);
            }
        }

        ViewGroup.LayoutParams frameParams = playerFrame.getLayoutParams();
        frameParams.height = fullOverlay
                ? ViewGroup.LayoutParams.MATCH_PARENT
                : computeNonFullscreenPlayerHeightPx();
        playerFrame.setLayoutParams(frameParams);
        ViewGroup.LayoutParams stageParams = playerStage.getLayoutParams();
        stageParams.height = fullOverlay
                ? ViewGroup.LayoutParams.MATCH_PARENT
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        playerStage.setLayoutParams(stageParams);

        ViewGroup.LayoutParams sectionParams = playerSection.getLayoutParams();
        sectionParams.height = fullOverlay
                ? ViewGroup.LayoutParams.MATCH_PARENT
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        if (sectionParams instanceof AppBarLayout.LayoutParams appBarChildLp) {
            appBarChildLp.setScrollFlags(fullOverlay ? 0 : AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL);
        }
        playerSection.setLayoutParams(sectionParams);

        if (!fullOverlay && mainAppBar != null) {
            mainAppBar.setExpanded(true, false);
        }
    }

    private void updateKeepScreenOn() {
        boolean keepOn = false;
        if (service != null && !service.isAudioOnly() && !service.isFloatingMiniPlayerActive()) {
            Player p = getActivePlayer();
            if (p != null) {
                int state = p.getPlaybackState();
                keepOn = p.isPlaying()
                        || (p.getPlayWhenReady() && state == Player.STATE_BUFFERING);
            }
        }
        if (keepOn) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (mainPlayerView != null) {
            mainPlayerView.setKeepScreenOn(keepOn);
        }
    }

    private void updateMobileControls(@Nullable Player player) {
        ExtractedVideo item = service != null ? service.getCurrentVideo() : null;
        if (downloadReadyVideo != item || (service != null && service.isLoading())) downloadReadyVideo = null;
        if (isDownloadReady(item)) downloadReadyVideo = item;
        mobileDownloadButton.setVisibility(downloadReadyVideo != null
                && !isConnectedToCarReceiver() && !service.isPlayingOffline() ? View.VISIBLE : View.INVISIBLE);
        boolean show = player != null && item != null && !isInPictureInPictureMode()
                && !service.isFloatingMiniPlayerActive();
        View fullTitle = mobileControls.findViewById(R.id.tp_fullscreen_title);
        fullTitle.setVisibility(fullscreen ? View.VISIBLE : View.INVISIBLE);
        if (show && isActivityResumed && player.isPlaying() && fullscreen && shortsViewer.isActive() && !service.isLoading()
                && player.getPlaybackState() == Player.STATE_READY) {
            service.prepareUpcomingShorts(shortsViewer.peekAhead(1), shortsViewer.peekAhead(2));
            loadMoreShorts(false);
        }
        mobileControls.setVisibility(show && (!fullscreen || !fullscreenControlsHidden)
                ? View.VISIBLE : View.GONE);
        mobileControls.findViewById(R.id.tp_player_fullscreen)
                .setVisibility(service != null && service.isAudioOnly() ? View.GONE : View.VISIBLE);
        if (show) {
            boolean showPause = player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_ENDED;
            if (showPause != mobilePlayIconShowsPause) {
                mobilePlayIconShowsPause = showPause;
                mobilePlayPause.setImageResource(showPause ? R.drawable.tp_phone_pause : R.drawable.tp_phone_play);
            }
            mobilePlayPause.setContentDescription(getString(showPause ? R.string.tp_pause : R.string.tp_play));
            mobilePlayPause.setEnabled(player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE));
            mobileRewind.setEnabled(player.isCommandAvailable(Player.COMMAND_SEEK_BACK));
            mobileForward.setEnabled(player.isCommandAvailable(Player.COMMAND_SEEK_FORWARD));
            boolean prevAvailable = shortsViewer.isActive() ? shortsViewer.canMove(-1) : service.hasPrevious();
            boolean nextAvailable = shortsViewer.isActive()
                    ? shortsViewer.canMove(1) || !shortFeedExhausted : service.hasNext();
            mobilePrev.setEnabled(prevAvailable);
            mobilePrev.setAlpha(prevAvailable ? 1f : .35f);
            mobileNext.setEnabled(nextAvailable);
            mobileNext.setAlpha(nextAvailable ? 1f : .35f);
            mobileRewind.setAlpha(mobileRewind.isEnabled() ? 1f : .35f);
            mobileForward.setAlpha(mobileForward.isEnabled() ? 1f : .35f);
        }
        refreshMobileProgress();
    }

    private void seekFromMobileProgress(int progress) {
        Player player = getActivePlayer();
        if (player != null && player.getDuration() > 0
                && player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
            player.seekTo(Math.round(player.getDuration() * (progress / 1000.0)));
        }
    }

    private void refreshMobileProgress() {
        uiHandler.removeCallbacks(mobileProgressTick);
        if (mobileControls.getVisibility() != View.VISIBLE) return;
        Player player = getActivePlayer();
        if (player == null) return;
        long duration = player.getDuration();
        mobileProgress.setEnabled(duration > 0
                && player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM));
        if (!mobileScrubbing) {
            int progress = duration > 0 ? (int) Math.min(1000L, player.getCurrentPosition() * 1000L / duration) : 0;
            int buffered = duration > 0 ? (int) Math.min(1000L, player.getBufferedPosition() * 1000L / duration) : 0;
            mobileProgress.setProgress(progress);
            mobileProgress.setSecondaryProgress(buffered);
            CharSequence time = duration > 0 ? getString(R.string.tp_phone_time,
                    android.text.format.DateUtils.formatElapsedTime(player.getCurrentPosition() / 1000L),
                    android.text.format.DateUtils.formatElapsedTime(duration / 1000L)) : "";
            if (!android.text.TextUtils.equals(time, mobileTime.getText())) mobileTime.setText(time);
        }
        if (isActivityResumed && (player.isPlaying() || player.isLoading())) {
            uiHandler.postDelayed(mobileProgressTick, 750L);
        }
    }

    private void refreshUi() {
        String commentVideoId = currentCommentVideoId();
        btnComments.setVisibility(commentVideoId == null ? View.GONE : View.VISIBLE);
        boolean queueAvailable = commentVideoId != null && service != null
                && !service.isAudioOnly() && canDockPlayer();
        btnPlayerQueue.setVisibility(queueAvailable ? View.VISIBLE : View.GONE);
        if (!queueAvailable) closeQueueDock();
        if (commentsDialog != null) commentsDialog.dismissUnless(commentVideoId);
        refreshTitleTranslateButton();
        refreshCarModeUi();
        if (service == null) {
            updateMobileControls(null);
            updateKeepScreenOn();
            return;
        }
        if (shortsViewer.isActive() && pendingShortUrl == null && !service.isShortClipMode()) {
            shortsViewer.clear();
            resetShortFeed();
            if (fullscreen) {
                setFullscreen(false);
                return;
            }
        } else if (!fullscreen && service.isShortClipMode()) {
            // Activity recreated while the service was still playing.
            service.setShortClipMode(false);
        }
        ExtractedVideo video = service.getCurrentVideo();
        boolean isLoading = service.isLoading();
        String error = service.getErrorMessage();

        updateMobileControls(getActivePlayer());
        if (video == null && !isLoading && error == null) {
            playerSection.setVisibility(View.GONE);
            playerOverlayTopBar.setVisibility(View.GONE);
            mainPlayerView.setPlayer(null);
            updateKeepScreenOn();
            updatePipParams();
            refreshList();
            return;
        }

        playerSection.setVisibility(View.VISIBLE);
        playerLoading.setVisibility(isLoading ? View.VISIBLE : View.GONE);
        if (!fullscreen && !isInPictureInPictureMode()) {
            updateNonFullscreenPlayerHeight();
        }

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
            updateKeepScreenOn();
            return;
        }
        if (!audioOnly && !service.isFloatingMiniPlayerActive()) {
            if (mainPlayerView.getPlayer() != player) {
                mainPlayerView.setPlayer(player);
            }
        } else if (!isInPictureInPictureMode()) {
            mainPlayerView.setPlayer(null);
        }
        updateKeepScreenOn();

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
            ((TextView) mobileControls.findViewById(R.id.tp_fullscreen_title)).setText(displayTitle);
            videoUploader.setText(video.item.uploader);
            videoStats.setText(formatVideoStats(video));
            videoStats.setVisibility(View.VISIBLE);
            if (!video.videoQualities.isEmpty()) {
                int idx = Math.min(service.getCurrentQualityIndex(), video.videoQualities.size() - 1);
                qualityLabel = video.videoQualities.get(idx).label;
            }
            modeBadge.setText(audioOnly ? "Audio Only" : qualityLabel);
            YouTubeRepository.VideoStats stats = YouTubeRepository.getCachedStats(video.videoId);
            boolean isAgeRestricted = video.ageRestricted || (stats != null && stats.ageRestricted);
            if (ageBadge != null) {
                ageBadge.setVisibility(isAgeRestricted ? View.VISIBLE : View.GONE);
            }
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
            boolean hasError = error != null && !isLoading;
            videoTitle.setText(hasError ? "Unable to play video" : "Loading YouTube video…");
            videoUploader.setText("");
            videoStats.setText("");
            videoStats.setVisibility(View.GONE);
            modeBadge.setText(hasError ? "Error" : "…");
            boolean isAgeRestricted = false;
            String pending = service.getPendingUrl();
            if (pending != null) {
                String pendingId = YouTubeRepository.extractVideoId(null, pending);
                YouTubeRepository.VideoStats stats = YouTubeRepository.getCachedStats(pendingId);
                isAgeRestricted = stats != null && stats.ageRestricted;
            }
            if (!isAgeRestricted && error != null) {
                String lowerErr = error.toLowerCase(Locale.ROOT);
                isAgeRestricted = lowerErr.contains("age") || lowerErr.contains("18+");
            }
            if (ageBadge != null) {
                ageBadge.setVisibility(isAgeRestricted ? View.VISIBLE : View.GONE);
            }
            btnOverlayQuality.setText("HD");
            btnDub.setText("Dub: Orig");
            btnDub.setTextColor(0xFFF3F4F6);
        }
        boolean ccOn = service.isSubtitlesEnabled();
        ImageButton playerCc = mobileControls.findViewById(R.id.tp_phone_cc);
        playerCc.setColorFilter(ccOn ? 0xFF6CF2CE : 0xFFFFFFFF);
        playerCc.setContentDescription(getString(ccOn ? R.string.tp_phone_captions_on : R.string.tp_captions));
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

        boolean canPrev = shortsViewer.isActive() ? shortsViewer.canMove(-1) : service.hasPrevious();
        boolean canNext = shortsViewer.isActive() ? shortsViewer.canMove(1) : service.hasNext();
        btnPrev.setEnabled(canPrev);
        btnNext.setEnabled(canNext);
        btnOverlayPrev.setAlpha(canPrev ? 1.0f : 0.4f);
        btnOverlayNext.setAlpha(canNext ? 1.0f : 0.4f);

        String speedText = service.getPlaybackSpeed() + "x";
        btnSpeed.setText(speedText);
        btnOverlaySpeed.setText(speedText);
        btnAudioOnly.setText(audioOnly ? R.string.tp_back_to_video : R.string.tp_audio_only);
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

    @Nullable private View guestHomePanel;

    private boolean showGuestHomeIfNeeded() {
        if (selectedTab != TAB_HOME || oAuthStore.isSignedIn()) {
            if (guestHomePanel != null) guestHomePanel.setVisibility(View.GONE);
            return false;
        }
        if (guestHomePanel == null) {
            FrameLayout listContainer = findViewById(R.id.list_container);
            guestHomePanel = getLayoutInflater().inflate(R.layout.tp_guest_home, listContainer, false);
            guestHomePanel.findViewById(R.id.tp_home_search).setOnClickListener(v -> openGuestHomeSearch());
            guestHomePanel.findViewById(R.id.tp_home_shorts).setOnClickListener(v -> openGuestHomeTab(TAB_SHORTS));
            guestHomePanel.findViewById(R.id.tp_home_playlists).setOnClickListener(v -> openGuestHomeTab(TAB_PLAYLISTS));
            guestHomePanel.findViewById(R.id.tp_home_sign_in).setOnClickListener(v -> showAccountDialog());
            listContainer.addView(guestHomePanel);
        }
        guestHomePanel.setVisibility(View.VISIBLE);
        videoList.setVisibility(View.INVISIBLE);
        emptyState.setVisibility(View.GONE);
        listLoading.setVisibility(View.GONE);
        playlistHeaderBar.setVisibility(View.GONE);
        if (queueHeaderBar != null) queueHeaderBar.setVisibility(View.GONE);
        return true;
    }

    private void openGuestHomeTab(int tabIndex) {
        TabLayout.Tab tab = tabs.getTabAt(tabIndex);
        if (tab != null) tab.select();
    }

    private void openGuestHomeSearch() {
        openGuestHomeTab(TAB_SEARCH);
        searchInput.requestFocus();
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        if (keyboard != null) searchInput.post(() -> keyboard.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT));
    }

    private void refreshList() {
        if (queueBrowseButton != null) queueBrowseButton.setVisibility(View.GONE);
        boolean showingPlaylistProgress = selectedTab == TAB_PLAYLISTS && playlistPending;
        if (browseHeading != null) {
            String section = switch (selectedTab) {
                case TAB_HOME -> getString(oAuthStore.isSignedIn() ? R.string.tp_for_you : R.string.tp_home);
                case TAB_SHORTS -> getString(R.string.tp_shorts);
                case TAB_PLAYLISTS -> activePlaylistVideos == null ? getString(R.string.tp_your_playlists) : activePlaylistTitle;
                case TAB_QUEUE -> getString(R.string.tp_play_queue);
                case TAB_HISTORY -> getString(R.string.tp_watch_history);
                case TAB_SEARCH -> getString(R.string.tp_search_results);
                default -> getString(R.string.tp_up_next);
            };
            browseHeading.setText(section == null ? getString(R.string.tp_playlist) : section);
        }
        if (showGuestHomeIfNeeded()) return;
        boolean showingProgress = showingPlaylistProgress
                || (selectedTab == TAB_SEARCH && searchPending)
                || (selectedTab == TAB_HOME && homeVideos.isEmpty() && homeFeedLoading)
                || (selectedTab == TAB_SHORTS && shortVideos.isEmpty() && (homeFeedLoading || moreFeedLoading));
        listLoading.setVisibility(showingProgress ? View.VISIBLE : View.GONE);
        if (showingPlaylistProgress) {
            videoList.setVisibility(View.INVISIBLE);
            emptyState.setText(getString(R.string.tp_loading_playlist));
            emptyState.setVisibility(View.VISIBLE);
            return;
        }
        videoList.setVisibility(View.VISIBLE);

        if (selectedTab == TAB_PLAYLISTS && activePlaylistVideos == null) {
            playlistHeaderBar.setVisibility(View.GONE);
            if (queueHeaderBar != null) queueHeaderBar.setVisibility(View.GONE);
            if (videoList.getAdapter() != playlistAdapter) {
                videoList.setAdapter(playlistAdapter);
            }
            List<PlaylistItem> combined = new ArrayList<>();
            if (getApplication() instanceof TubePocketApp app) {
                combined.addAll(app.getLocalPlaylistStore().getPlaylistSummaries());
            }
            combined.addAll(myPlaylists);
            playlistAdapter.setItems(combined);
            emptyState.setText(oAuthStore.isSignedIn()
                    ? getString(R.string.tp_empty_phone_playlists_signed)
                    : getString(R.string.tp_empty_phone_playlists_guest));
            emptyState.setVisibility(combined.isEmpty() ? View.VISIBLE : View.GONE);
            return;
        }

        if (videoList.getAdapter() != adapter) {
            videoList.setAdapter(adapter);
        }

        List<VideoItem> data;
        String actionLabel = getString(R.string.tp_add_queue_short);
        String emptyText;

        if (selectedTab == TAB_PLAYLISTS) {
            if (queueHeaderBar != null) queueHeaderBar.setVisibility(View.GONE);
            playlistHeaderBar.setVisibility(View.VISIBLE);
            playlistHeaderTitle.setText(activePlaylistTitle != null ? activePlaylistTitle : getString(R.string.tp_playlist));
            if (btnPlaylistDelete != null) {
                btnPlaylistDelete.setVisibility(activeLocalPlaylistId != null ? View.VISIBLE : View.GONE);
            }
            if (activeLocalPlaylistId != null) {
                actionLabel = getString(R.string.tp_remove);
            }
            data = activePlaylistVideos != null ? activePlaylistVideos : List.of();
            emptyText = getString(R.string.tp_no_playable_playlist);
        } else {
            playlistHeaderBar.setVisibility(View.GONE);
            if (btnPlaylistDelete != null) btnPlaylistDelete.setVisibility(View.GONE);
            if (selectedTab == TAB_HOME) {
                if (queueHeaderBar != null) queueHeaderBar.setVisibility(View.GONE);
                data = homeVideos;
                emptyText = oAuthStore.isSignedIn()
                        ? (showingProgress ? getString(R.string.tp_loading_recommendations) : getString(R.string.tp_no_recommendations))
                        : getString(R.string.tp_sign_in_for_recommendations);
            } else if (selectedTab == TAB_SHORTS) {
                if (queueHeaderBar != null) queueHeaderBar.setVisibility(View.GONE);
                data = shortVideos;
                emptyText = !oAuthStore.isSignedIn()
                        ? getString(R.string.tp_sign_in_for_shorts)
                        : (homeFeedLoading || moreFeedLoading) ? getString(R.string.tp_loading_shorts)
                        : moreFeedFailed ? getString(R.string.tp_more_shorts_failed)
                        : getString(R.string.tp_no_shorts);
            } else if (selectedTab == TAB_QUEUE) {
                if (service != null) {
                    data = service.getQueue();
                } else if (getApplication() instanceof TubePocketApp app) {
                    data = app.getQueueStore().getAll();
                } else {
                    data = List.of();
                }
                if (queueHeaderBar != null) {
                    queueHeaderBar.setVisibility(data.isEmpty() ? View.GONE : View.VISIBLE);
                }
                if (queueHeaderTitle != null) {
                    queueHeaderTitle.setText(getString(R.string.tp_queue_count, data.size()));
                }
                actionLabel = getString(R.string.tp_remove);
                emptyText = getString(R.string.tp_browse_queue_phone);
            } else if (selectedTab == TAB_HISTORY) {
                if (queueHeaderBar != null) queueHeaderBar.setVisibility(View.GONE);
                data = getApplication() instanceof TubePocketApp app
                        ? app.getHistoryStore().getAll()
                        : List.of();
                emptyText = getString(R.string.tp_no_history);
            } else {
                if (queueHeaderBar != null) queueHeaderBar.setVisibility(View.GONE);
                if (hasSearchResults) {
                    data = searchResults;
                    emptyText = searchPending ? getString(R.string.tp_searching_youtube)
                            : searchFailed ? getString(R.string.tp_search_failed)
                            : getString(R.string.tp_no_search_results);
                } else if (service != null && service.getCurrentVideo() != null) {
                    data = service.getCurrentVideo().relatedVideos;
                    emptyText = getString(R.string.tp_no_related);
                } else {
                    data = List.of();
                    emptyText = getString(R.string.tp_play_for_up_next);
                }
            }
        }

        adapter.setItems(data, actionLabel);
        emptyState.setText(emptyText);
        emptyState.setVisibility(data.isEmpty() ? View.VISIBLE : View.GONE);
        if (queueBrowseButton != null && selectedTab == TAB_QUEUE && data.isEmpty()
                && isWideLayout(getResources().getConfiguration())) {
            queueBrowseButton.setVisibility(View.VISIBLE);
        }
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
        if (intent != null && "vn.local.tubepocket.OPEN_DOWNLOADS".equals(intent.getAction())) {
            if (videoList != null) videoList.post(this::showOfflineDownloads);
            return;
        }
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
        if (headerInfo != null) headerInfo.setText("TubePocket");
        btnAccount.setText(oAuthStore.isSignedIn() ? R.string.tp_account : R.string.tp_sign_in);
    }

    private boolean isHomeFeedTab() {
        return selectedTab == TAB_HOME || selectedTab == TAB_SHORTS;
    }

    private void onHomeFeedTabSelected() {
        emptyFeedPages = 0;
        moreFeedFailed = false;
        videoList.post(() -> loadNextFeedIfNeeded(false));
    }

    private void loadNextFeedIfNeeded(boolean fromScroll) {
        if (!isHomeFeedTab() || fullscreen || isFinishing() || isDestroyed() || !oAuthStore.isSignedIn()
                || homeFeedLoading || moreFeedLoading || (!fromScroll && moreFeedFailed)
                || (!fromScroll && emptyFeedPages >= 3) || homeCursor == null
                || homeCursor.nextToken == null) return;
        if (!(videoList.getLayoutManager() instanceof LinearLayoutManager manager)) return;
        final int requestedTab = selectedTab;
        int count = requestedTab == TAB_SHORTS ? shortVideos.size() : homeVideos.size();
        int lastVisible = manager.findLastVisibleItemPosition();
        if (count > 0 && lastVisible < Math.max(0, count - 7)) return;

        final YouTubeAccountApi.HomeResult cursor = homeCursor;
        final int generation = homeFeedGeneration;
        moreFeedLoading = true;
        moreFeedFailed = false;
        YouTubeAccountApi.fetchMoreHome(oAuthStore, cursor, new YouTubeAccountApi.Callback<>() {
            @Override public void onSuccess(@NonNull YouTubeAccountApi.HomeResult result) {
                if (generation != homeFeedGeneration || isDestroyed()) return;
                moreFeedLoading = false;
                int previousCount = requestedTab == TAB_SHORTS ? shortVideos.size() : homeVideos.size();
                addUniqueFeedItems(homeVideos, result.videos);
                addUniqueFeedItems(shortVideos, result.shorts);
                if (result.nextToken != null && !consumedFeedTokens.add(cursor.nextToken)) {
                    homeCursor = null;
                } else if (result.nextToken != null && consumedFeedTokens.contains(result.nextToken)) {
                    homeCursor = null;
                } else {
                    homeCursor = result;
                }
                int currentCount = requestedTab == TAB_SHORTS ? shortVideos.size() : homeVideos.size();
                emptyFeedPages = currentCount > previousCount ? 0 : emptyFeedPages + 1;
                android.util.Log.i("TubePocketFeed", "Appended feed page: videos=" + homeVideos.size()
                        + " shorts=" + shortVideos.size() + " more="
                        + (homeCursor != null && homeCursor.nextToken != null));
                if (isHomeFeedTab()) {
                    refreshList();
                    if (selectedTab == requestedTab && currentCount == previousCount) {
                        videoList.post(() -> loadNextFeedIfNeeded(false));
                    }
                }
            }
            @Override public void onError(@NonNull Throwable error) {
                if (generation != homeFeedGeneration || isDestroyed()) return;
                moreFeedLoading = false;
                moreFeedFailed = true;
                android.util.Log.w("TubePocketFeed", "Could not load the next feed page");
                if (isHomeFeedTab()) {
                    refreshList();
                    Toast.makeText(MainActivity.this,
                            "Couldn't load more. Scroll again to retry.", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private static void addUniqueFeedItems(@NonNull List<VideoItem> dest,
                                           @NonNull List<VideoItem> incoming) {
        java.util.HashSet<String> known = new java.util.HashSet<>();
        for (VideoItem item : dest) known.add(item.url);
        for (VideoItem item : incoming) {
            if (known.add(item.url)) dest.add(item);
        }
    }

    private void loadSignedInAccountAndFeeds() {
        if (!oAuthStore.isSignedIn()) return;
        final int generation = ++homeFeedGeneration;
        YouTubeAccountApi.fetchAccountProfile(oAuthStore, new YouTubeAccountApi.Callback<>() {
            @Override
            public void onSuccess(@NonNull String name) {
                if (generation != homeFeedGeneration || isDestroyed() || !oAuthStore.isSignedIn()) return;
                updateAccountButton();
            }

            @Override
            public void onError(@NonNull Throwable error) {
                if (generation != homeFeedGeneration || isDestroyed() || !oAuthStore.isSignedIn()) return;
                updateAccountButton();
            }
        });

        homeFeedLoading = true;
        moreFeedLoading = false;
        moreFeedFailed = false;
        emptyFeedPages = 0;
        if (selectedTab == TAB_SHORTS) refreshList();
        YouTubeAccountApi.fetchHomeRecommendations(oAuthStore, new YouTubeAccountApi.Callback<>() {
            @Override
            public void onSuccess(@NonNull YouTubeAccountApi.HomeResult result) {
                if (generation != homeFeedGeneration || isDestroyed()) return;
                homeFeedLoading = false;
                homeSourceLabel = result.sourceLabel;
                homeCursor = result;
                consumedFeedTokens.clear();
                homeVideos.clear();
                shortVideos.clear();
                homeVideos.addAll(result.videos);
                shortVideos.addAll(result.shorts);
                android.util.Log.i("TubePocketFeed", "Loaded first feed page: videos=" + homeVideos.size()
                        + " shorts=" + shortVideos.size() + " more=" + (result.nextToken != null));
                TabLayout.Tab homeTab = tabs.getTabAt(TAB_HOME);
                if (homeTab != null) {
                    homeTab.setText("Subscriptions Feed".equals(homeSourceLabel) ? R.string.tp_subscriptions_short : R.string.tp_home);
                }
                if (isHomeFeedTab()) {
                    refreshList();
                    videoList.post(() -> loadNextFeedIfNeeded(false));
                }
            }

            @Override
            public void onError(@NonNull Throwable error) {
                if (generation != homeFeedGeneration || isDestroyed()) return;
                homeFeedLoading = false;
                if (isHomeFeedTab()) {
                    refreshList();
                    Toast.makeText(MainActivity.this,
                            "Home feed error: " + error.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }
        });

        YouTubeAccountApi.fetchMyPlaylists(oAuthStore, new YouTubeAccountApi.Callback<>() {
            @Override
            public void onSuccess(@NonNull List<PlaylistItem> playlists) {
                if (generation != homeFeedGeneration || isDestroyed() || !oAuthStore.isSignedIn()) return;
                myPlaylists.clear();
                myPlaylists.addAll(playlists);
                if (selectedTab == TAB_PLAYLISTS && activePlaylistVideos == null) {
                    refreshList();
                }
            }

            @Override
            public void onError(@NonNull Throwable error) {
                if (generation != homeFeedGeneration || isDestroyed() || !oAuthStore.isSignedIn()) return;
                if (selectedTab == TAB_PLAYLISTS) {
                    Toast.makeText(MainActivity.this,
                            "Playlists error: " + error.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void openAccountPlaylist(@NonNull PlaylistItem item) {
        final int generation = ++playlistGeneration;
        playlistPending = false;
        if (LocalPlaylistStore.isLocalId(item.id)
                && getApplication() instanceof TubePocketApp app) {
            activeLocalPlaylistId = item.id;
            activeRemotePlaylist = null;
            activePlaylistTitle = item.title;
            activePlaylistVideos = new ArrayList<>(app.getLocalPlaylistStore().getVideos(item.id));
            refreshList();
            return;
        }
        activeLocalPlaylistId = null;
        activeRemotePlaylist = item;
        activePlaylistTitle = item.title;
        activePlaylistVideos = new ArrayList<>();
        playlistPending = true;
        refreshList();
        emptyState.setVisibility(View.GONE);
        playlistHeaderBar.setVisibility(View.VISIBLE);
        playlistHeaderTitle.setText(item.title);

        YouTubeAccountApi.fetchPlaylistVideos(oAuthStore, item.id, new YouTubeAccountApi.Callback<>() {
            @Override
            public void onSuccess(@NonNull List<VideoItem> result) {
                if (generation != playlistGeneration || isDestroyed() || !oAuthStore.isSignedIn()) return;
                playlistPending = false;
                activePlaylistVideos = new ArrayList<>(result);
                refreshList();
            }

            @Override
            public void onError(@NonNull Throwable error) {
                if (generation != playlistGeneration || isDestroyed() || !oAuthStore.isSignedIn()) return;
                playlistPending = false;
                Toast.makeText(MainActivity.this,
                        "Failed to load playlist: " + error.getMessage(), Toast.LENGTH_LONG).show();
                refreshList();
            }
        });
    }

    private void openPublicPlaylist(@NonNull String url) {
        final int generation = ++playlistGeneration;
        playlistPending = false;
        TabLayout.Tab plTab = tabs.getTabAt(TAB_PLAYLISTS);
        if (plTab != null) plTab.select();
        selectedTab = TAB_PLAYLISTS;
        activeLocalPlaylistId = null;
        activeRemotePlaylist = null;
        activePlaylistTitle = "Loading playlist…";
        activePlaylistVideos = new ArrayList<>();
        playlistPending = true;
        refreshList();
        emptyState.setVisibility(View.GONE);
        playlistHeaderBar.setVisibility(View.VISIBLE);
        playlistHeaderTitle.setText(activePlaylistTitle);

        YouTubeRepository.loadPlaylist(url, new YouTubeRepository.Callback<>() {
            @Override
            public void onSuccess(@NonNull YouTubeRepository.PublicPlaylistResult result) {
                if (generation != playlistGeneration || isDestroyed()) return;
                playlistPending = false;
                activePlaylistTitle = result.title;
                activePlaylistVideos = new ArrayList<>(result.videos);
                refreshList();
            }

            @Override
            public void onError(@NonNull Throwable error) {
                if (generation != playlistGeneration || isDestroyed()) return;
                playlistPending = false;
                activePlaylistVideos = null;
                activePlaylistTitle = null;
                Toast.makeText(MainActivity.this,
                        "Playlist error: " + error.getMessage(), Toast.LENGTH_LONG).show();
                refreshList();
            }
        });
    }

    private void launchYouTubeWebSignIn() {
        webSignInLauncher.launch(new Intent(this, YouTubeWebSignInActivity.class));
    }

    @Nullable private AlertDialog accountDialog;

    private View buildLockscreenControlSetting() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        float density = getResources().getDisplayMetrics().density;
        int side = Math.round(24 * density);
        box.setPadding(side, Math.round(6 * density), side, Math.round(4 * density));
        SwitchCompat toggle = new SwitchCompat(this);
        toggle.setText(R.string.tp_lock_controls);
        toggle.setFocusable(true);
        toggle.setChecked(PlaybackService.showsLockscreenControls(this));
        toggle.setOnCheckedChangeListener((button, checked) ->
                PlaybackService.setShowsLockscreenControls(this, checked));
        box.addView(toggle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView note = new TextView(this);
        note.setText(R.string.tp_lock_controls_tip);
        box.addView(note);
        MaterialButton offline = new MaterialButton(this);
        offline.setText(R.string.tp_offline_downloads);
        offline.setOnClickListener(v -> {
            if (accountDialog != null) accountDialog.dismiss();
            showOfflineDownloads();
        });
        box.addView(offline);
        MaterialButton diagnostics = new MaterialButton(this);
        diagnostics.setText(R.string.tp_playback_details);
        diagnostics.setMinHeight(Math.round(48 * density));
        diagnostics.setOnClickListener(view -> {
            if (accountDialog != null) accountDialog.dismiss();
            new AlertDialog.Builder(this).setTitle(R.string.tp_playback_details)
                    .setMessage(PlaybackDiagnostics.summary(this))
                    .setNeutralButton(R.string.tp_clear_app_events, (d, w) -> PlaybackDiagnostics.clear(this))
                    .setPositiveButton(R.string.tp_close, null).show();
        });
        box.addView(diagnostics);
        MaterialButton language = new MaterialButton(this);
        language.setText(AppLanguage.label(this));
        language.setAllCaps(false);
        language.setFocusable(true);
        language.setMinHeight(Math.round(48 * density));
        language.setOnClickListener(v -> {
            if (accountDialog != null) accountDialog.dismiss();
            AppLanguage.showPicker(this);
        });
        box.addView(language, 0);
        MaterialButton translateTitles = new MaterialButton(this);
        translateTitles.setText(titleTranslateLangCode == null ? getString(R.string.tp_translate_video_titles)
                : getString(R.string.tp_title_translation_language, titleTranslateLangCode.toUpperCase(Locale.ROOT)));
        translateTitles.setOnClickListener(v -> {
            if (accountDialog != null) accountDialog.dismiss();
            showTitleTranslationDialog();
        });
        box.addView(translateTitles);
        return box;
    }

    private void showAccountDialog() {
        if (oAuthStore.isSignedIn()) {
            String name = oAuthStore.getAccountName();
            String email = oAuthStore.getAccountEmail();
            String display = (name != null && !name.isEmpty()) ? name : getString(R.string.tp_signed_in);
            String emailLine = (email != null && !email.trim().isEmpty())
                    ? email.trim()
                    : getString(R.string.tp_email_unavailable);
            boolean unrestricted = isIgnoringBatteryOptimizations();
            StringBuilder msg = new StringBuilder();
            String feed = "Subscriptions Feed".equals(homeSourceLabel)
                    ? getString(R.string.tp_subscriptions_feed)
                    : "Home Recommendations".equals(homeSourceLabel)
                        ? getString(R.string.tp_home_recommendations) : homeSourceLabel;
            int batteryStatus = unrestricted ? R.string.tp_battery_unrestricted : R.string.tp_battery_optimized;
            msg.append(getString(R.string.tp_account_line, display))
                    .append('\n').append(getString(R.string.tp_email_line, emailLine))
                    .append('\n').append(getString(R.string.tp_feed_line, feed))
                    .append('\n').append(getString(R.string.tp_playlists_loaded, myPlaylists.size()))
                    .append('\n').append(getString(R.string.tp_background_audio, getString(batteryStatus)));
            AlertDialog.Builder dlg = new AlertDialog.Builder(this)
                    .setTitle(R.string.tp_youtube_account)
                    .setMessage(msg.toString())
                    .setView(buildLockscreenControlSetting())
                    .setPositiveButton(R.string.tp_refresh_feeds, (d, w) -> loadSignedInAccountAndFeeds())
                    .setNegativeButton(R.string.tp_sign_out, (d, w) -> {
                        oAuthStore.signOut();
                        android.webkit.CookieManager cookies = android.webkit.CookieManager.getInstance();
                        cookies.removeAllCookies(ignored -> cookies.flush());
                        android.webkit.WebStorage.getInstance().deleteAllData();
                        homeFeedGeneration++;
                        playlistGeneration++;
                        homeFeedLoading = moreFeedLoading = moreFeedFailed = false;
                        homeCursor = null;
                        consumedFeedTokens.clear();
                        shortVideos.clear();
                        homeVideos.clear();
                        myPlaylists.clear();
                        activePlaylistVideos = null;
                        activePlaylistTitle = null;
                        activeRemotePlaylist = null;
                        playlistPending = false;
                        updateAccountButton();
                        refreshList();
                        Toast.makeText(this, R.string.tp_signed_out, Toast.LENGTH_SHORT).show();
                    });
            if (!unrestricted) {
                dlg.setNeutralButton(R.string.tp_allow_background, (d, w) -> requestIgnoreBatteryOptimizations());
            } else {
                dlg.setNeutralButton(R.string.tp_close, null);
            }
            accountDialog = dlg.show();
            return;
        }

        boolean unrestricted = isIgnoringBatteryOptimizations();
        LinearLayout guestOptions = (LinearLayout) buildLockscreenControlSetting();
        float density = getResources().getDisplayMetrics().density;
        MaterialButton browserSignIn = new MaterialButton(this);
        browserSignIn.setText(R.string.tp_youtube_browser_sign_in);
        browserSignIn.setAllCaps(false);
        browserSignIn.setMinHeight(Math.round(48 * density));
        browserSignIn.setOnClickListener(v -> {
            if (accountDialog != null) accountDialog.dismiss();
            launchYouTubeWebSignIn();
        });
        guestOptions.addView(browserSignIn, 0);

        MaterialButton importCookies = new MaterialButton(this);
        importCookies.setText(R.string.tp_import_cookies);
        importCookies.setAllCaps(false);
        importCookies.setMinHeight(Math.round(48 * density));
        importCookies.setOnClickListener(v -> {
            if (accountDialog != null) accountDialog.dismiss();
            showCookieSignInDialog();
        });
        guestOptions.addView(importCookies, 1);

        if (!unrestricted) {
            MaterialButton allowBackground = new MaterialButton(this);
            allowBackground.setText(R.string.tp_allow_background);
            allowBackground.setAllCaps(false);
            allowBackground.setMinHeight(Math.round(48 * density));
            allowBackground.setOnClickListener(v -> {
                if (accountDialog != null) accountDialog.dismiss();
                requestIgnoreBatteryOptimizations();
            });
            guestOptions.addView(allowBackground, 2);
        }
        MaterialButton cancelSignIn = new MaterialButton(this);
        cancelSignIn.setText(R.string.tp_cancel);
        cancelSignIn.setAllCaps(false);
        cancelSignIn.setMinHeight(Math.round(48 * density));
        cancelSignIn.setOnClickListener(v -> {
            if (accountDialog != null) accountDialog.dismiss();
        });
        guestOptions.addView(cancelSignIn, unrestricted ? 2 : 3);
        ScrollView guestOptionsScroll = new ScrollView(this);
        guestOptionsScroll.setFillViewport(false);
        guestOptionsScroll.addView(guestOptions);
        guestOptionsScroll.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(300 * density)));
        AlertDialog.Builder guestDlg = new AlertDialog.Builder(this)
                .setTitle(R.string.tp_youtube_sign_in)
                .setMessage(getString(R.string.tp_youtube_sign_in_explanation) + "\n\n"
                        + getString(R.string.tp_background_audio, getString(
                                unrestricted ? R.string.tp_battery_unrestricted : R.string.tp_battery_optimized)))
                .setView(guestOptionsScroll);
        accountDialog = guestDlg.show();
    }

    private void showCookieSignInDialog() {
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, pad / 2);
        scroll.addView(box);

        TextView help = new TextView(this);
        help.setText(R.string.tp_cookie_signin_help);
        help.setTextSize(13f);
        box.addView(help);

        EditText cookieInput = new EditText(this);
        cookieInput.setHint(R.string.tp_cookie_input_hint);
        cookieInput.setMinLines(4);
        cookieInput.setMaxLines(8);
        cookieInput.setGravity(Gravity.TOP | Gravity.START);
        cookieInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        box.addView(cookieInput);
        activeCookieInput = cookieInput;

        MaterialButton btnImport = new MaterialButton(this);
        btnImport.setText(R.string.tp_import_cookies);
        btnImport.setAllCaps(false);
        btnImport.setOnClickListener(v -> cookieFileLauncher.launch(new String[]{"text/*", "*/*"}));
        box.addView(btnImport);

        TextView errorText = new TextView(this);
        errorText.setTextColor(0xFFFF8A80);
        errorText.setTextSize(12f);
        errorText.setVisibility(View.GONE);
        box.addView(errorText);

        MaterialButton btnSignIn = new MaterialButton(this);
        btnSignIn.setText(R.string.tp_cookie_sign_in);
        btnSignIn.setAllCaps(false);
        box.addView(btnSignIn);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.tp_browser_cookie_sign_in)
                .setView(scroll)
                .setNegativeButton(R.string.tp_cancel, null)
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
        if (service == null) {
            pendingLaunchUrl = url;
            pendingShortcutId = shortcutId;
            return;
        }
        if ((shortcutId == null || shortcutId.isEmpty())
                && (isConnectedToCarReceiver() || isKnownShort(new VideoItem(url, "", "", null, -1)))) {
            pendingMiniPlayerAfterLoad = false;
            playUrl(url);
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
        clipboardLabel.setText(getString(R.string.tp_copied_label, found));
        clipboardBanner.setVisibility(View.VISIBLE);
    }

    private void dismissClipboardBanner(@Nullable String url) {
        if (url != null) {
            lastDismissedClipboardUrl = url;
        }
        clipboardUrl = null;
        clipboardBanner.setVisibility(View.GONE);
    }

    private void enqueueVideoItem(@NonNull VideoItem item) {
        if (service != null) {
            service.enqueue(item);
        } else if (getApplication() instanceof TubePocketApp app) {
            QueueStore store = app.getQueueStore();
            List<VideoItem> current = store.getAll();
            if (!current.contains(item)) {
                current.add(item);
                store.saveAll(current);
            }
        }
        Toast.makeText(this, "Added to queue", Toast.LENGTH_SHORT).show();
    }

    private void removeQueueVideoItem(@NonNull VideoItem item) {
        if (service != null) {
            service.removeFromQueue(item);
        } else if (getApplication() instanceof TubePocketApp app) {
            app.getQueueStore().remove(item);
        }
        Toast.makeText(this, "Removed from queue", Toast.LENGTH_SHORT).show();
    }

    private boolean canReloadActiveVideo() {
        return service != null
                && (service.getCurrentVideo() != null || service.getPendingUrl() != null);
    }

    private void handleRefreshAction() {
        if (isHomeFeedTab()) {
            if (oAuthStore.isSignedIn()) {
                loadSignedInAccountAndFeeds();
                Toast.makeText(this, "Refreshing feeds…", Toast.LENGTH_SHORT).show();
            } else if (canReloadActiveVideo()) {
                reloadCurrentVideo();
            } else {
                refreshList();
                Toast.makeText(this, "Sign in to refresh Home feeds", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (selectedTab == TAB_PLAYLISTS) {
            if (activeLocalPlaylistId != null && getApplication() instanceof TubePocketApp app) {
                activePlaylistVideos = new ArrayList<>(
                        app.getLocalPlaylistStore().getVideos(activeLocalPlaylistId));
                refreshList();
                Toast.makeText(this, "Refreshed playlist", Toast.LENGTH_SHORT).show();
            } else if (activeRemotePlaylist != null) {
                openAccountPlaylist(activeRemotePlaylist);
                Toast.makeText(this, "Refreshing playlist…", Toast.LENGTH_SHORT).show();
            } else if (oAuthStore.isSignedIn()) {
                loadSignedInAccountAndFeeds();
                Toast.makeText(this, "Refreshing playlists…", Toast.LENGTH_SHORT).show();
            } else {
                refreshList();
            }
            return;
        }
        if (selectedTab == TAB_SEARCH) {
            String query = searchInput.getText() != null
                    ? searchInput.getText().toString().trim() : "";
            if (!query.isEmpty()) {
                submitSearchOrUrl();
            } else if (canReloadActiveVideo()) {
                reloadCurrentVideo();
            } else {
                refreshList();
            }
            return;
        }
        if (service != null && service.getCurrentVideo() == null && service.getPendingUrl() != null) {
            reloadCurrentVideo();
        } else {
            refreshUi();
            refreshList();
            Toast.makeText(this, "Refreshed", Toast.LENGTH_SHORT).show();
        }
    }

    private void reloadCurrentVideo() {
        if (service != null && service.isPlayingOffline()) return;
        if (service == null) return;
        ExtractedVideo video = service.getCurrentVideo();
        String url = video != null ? video.item.url : service.getPendingUrl();
        if (url == null || url.isEmpty()) return;
        Player p = getActivePlayer();
        long pos = (video != null && p != null) ? Math.max(0L, p.getCurrentPosition()) : 0L;
        boolean playWhenReady = (video == null || p == null) || p.getPlayWhenReady();
        service.reloadVideoWithState(url, pos, playWhenReady);
        Toast.makeText(this, "Refreshing video…", Toast.LENGTH_SHORT).show();
    }

    private static final class DownloadChoice {
        final String label;
        final String key;
        final String url;
        @Nullable final String audioUrl;
        final boolean audio;
        DownloadChoice(String label, String key, String url, @Nullable String audioUrl, boolean audio) {
            this.label = label;
            this.key = key;
            this.url = url;
            this.audioUrl = audioUrl;
            this.audio = audio;
        }
    }

    private boolean isDownloadReady(@Nullable ExtractedVideo video) {
        if (video == null || service == null || service.isLoading() || service.isPlayingOffline()
                || isConnectedToCarReceiver() || service.getCurrentVideo() != video) return false;
        Player active = getActivePlayer();
        if (active == null || active.getPlayerError() != null) return false;
        int state = active.getPlaybackState();
        return state == Player.STATE_READY || state == Player.STATE_ENDED
                || (state == Player.STATE_BUFFERING && downloadReadyVideo == video);
    }

    @Nullable
    private String downloadUnavailableReason(@NonNull ExtractedVideo video) {
        if (service != null && service.isPlayingOffline()) return getString(R.string.tp_phone_no_download_offline);
        if (!isDownloadReady(video)) return getString(R.string.tp_phone_no_download_wait);
        if (video.ageRestricted) return getString(R.string.tp_phone_no_download_restricted);
        Player active = getActivePlayer();
        if (active.isCurrentMediaItemLive()) return getString(R.string.tp_phone_no_download_live);
        if (video.item.durationSeconds <= 0 && active.getDuration() <= 0)
            return getString(R.string.tp_phone_no_download_format);
        return null;
    }

    private List<DownloadChoice> downloadChoices(@Nullable ExtractedVideo video) {
        ArrayList<DownloadChoice> choices = new ArrayList<>();
        if (video == null) return choices;
        for (ExtractedVideo.QualityOption quality : video.getOfflineVideoChoices()) {
            if (OfflineStore.supportsUrl(quality.videoUrl)
                    && (quality.audioUrl == null || OfflineStore.supportsUrl(quality.audioUrl))) {
                choices.add(new DownloadChoice(getString(R.string.tp_phone_video_format, quality.label),
                        quality.label + " video", quality.videoUrl, quality.audioUrl, false));
            }
        }
        if (OfflineStore.supportsUrl(video.bestAudioUrl)) {
            choices.add(new DownloadChoice(getString(R.string.tp_audio_only),
                    "Audio only", video.bestAudioUrl, null, true));
        }
        return choices;
    }

    private void showDownloadChoices(@NonNull ExtractedVideo video) {
        String reason = downloadUnavailableReason(video);
        List<DownloadChoice> choices = reason == null ? downloadChoices(video) : java.util.Collections.emptyList();
        if (choices.isEmpty()) {
            new AlertDialog.Builder(this).setTitle(R.string.tp_download_for_offline)
                    .setMessage(reason != null ? reason : getString(R.string.tp_phone_no_download_format))
                    .setPositiveButton(R.string.tp_close, null).show();
            return;
        }
        String[] labels = new String[choices.size()];
        for (int i = 0; i < choices.size(); i++) labels[i] = choices.get(i).label;
        new AlertDialog.Builder(this).setTitle(R.string.tp_download_for_offline)
                .setItems(labels, (dialog, which) -> {
                    DownloadChoice choice = choices.get(which);
                    new AlertDialog.Builder(this).setTitle(getString(R.string.tp_phone_save_format, choice.label))
                            .setMessage(R.string.tp_phone_save_permission)
                            .setNegativeButton(R.string.tp_cancel, null)
                            .setPositiveButton(R.string.tp_download, (confirm, button) -> {
                                String noLongerAvailable = downloadUnavailableReason(video);
                                if (noLongerAvailable != null) {
                                    Toast.makeText(this, noLongerAvailable,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                boolean accepted = OfflineQueueService.enqueue(this, video.item,
                                        choice.url, choice.audioUrl, choice.key, choice.audio);
                                Toast.makeText(this, accepted
                                        ? R.string.tp_phone_added_download
                                        : R.string.tp_phone_already_download,
                                        Toast.LENGTH_SHORT).show();
                                if (accepted) showOfflineDownloads();
                            }).show();
                }).setNegativeButton(R.string.tp_cancel, null).show();
    }

    private String localDownloadQuality(@NonNull String label) {
        if ("Audio only".equalsIgnoreCase(label)) return getString(R.string.tp_audio_only);
        if (label.endsWith(" video")) {
            return getString(R.string.tp_download_video_format, label.substring(0, label.length() - 6));
        }
        return label;
    }

    private void showOfflineDownloads() {
        if (OfflineQueueService.snapshot().isEmpty()) {
            showSavedDownloads(true);
            return;
        }
        LinearLayout roster = new LinearLayout(this);
        roster.setOrientation(LinearLayout.VERTICAL);
        float density = getResources().getDisplayMetrics().density;
        int pad = Math.round(20f * density);
        roster.setPadding(pad, pad / 2, pad, 0);
        TextView status = new TextView(this);
        status.setTextSize(16);
        roster.addView(status);
        android.widget.ListView queueList = new android.widget.ListView(this);
        roster.addView(queueList, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.round(216 * density)));
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_list_item_1, new ArrayList<>());
        queueList.setAdapter(adapter);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.tp_downloads)
                .setView(roster)
                .setPositiveButton(R.string.tp_saved_files, (d, w) -> showSavedDownloads(false))
                .setNegativeButton(R.string.tp_close, null)
                .setNeutralButton(R.string.tp_pause_queue, null).create();
        List<OfflineQueueService.Job> displayed = new ArrayList<>();
        List<String> lastRows = new ArrayList<>();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing() || isDestroyed()) return;
                OfflineQueueService.Job current = OfflineQueueService.active();
                boolean paused = OfflineQueueService.isPaused();
                int percent = OfflineStore.percent();
                String stateText = current == null ? getString(OfflineQueueService.pendingCount() == 0
                        ? R.string.tp_queue_empty : paused ? R.string.tp_paused_queue_state : R.string.tp_starting_download)
                        : (percent < 0 ? getString(R.string.tp_downloading)
                            : getString(R.string.tp_download_percent, percent))
                            + (paused ? " · " + getString(R.string.tp_queue_pauses_after_item) : "");
                if (!android.text.TextUtils.equals(status.getText(), stateText)) status.setText(stateText);
                android.widget.Button pauseButton = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
                String pauseLabel = getString(paused ? R.string.tp_resume_queue : R.string.tp_pause_queue);
                if (!android.text.TextUtils.equals(pauseButton.getText(), pauseLabel))
                    pauseButton.setText(pauseLabel);
                List<OfflineQueueService.Job> latest = OfflineQueueService.snapshot();
                List<String> rows = new ArrayList<>();
                for (OfflineQueueService.Job job : latest) {
                    rows.add(getString(job == current ? R.string.tp_download_item : R.string.tp_waiting_item,
                            job.item.title + " · " + localDownloadQuality(job.quality)));
                }
                displayed.clear();
                displayed.addAll(latest);
                if (!rows.equals(lastRows)) {
                    lastRows.clear();
                    lastRows.addAll(rows);
                    adapter.setNotifyOnChange(false);
                    adapter.clear();
                    adapter.addAll(rows);
                    adapter.notifyDataSetChanged();
                }
                handler.postDelayed(this, 1500L);
            }
        };
        queueList.setOnItemClickListener((parent, view, pos, rowId) -> {
            if (pos < 0 || pos >= displayed.size()) return;
            OfflineQueueService.Job job = displayed.get(pos);
            boolean active = job == OfflineQueueService.active();
            int action = active ? R.string.tp_cancel_download_action : R.string.tp_remove_from_queue_action;
            new AlertDialog.Builder(this).setTitle(active ? R.string.tp_cancel_download : R.string.tp_remove_from_queue)
                    .setMessage(job.item.title)
                    .setNegativeButton(R.string.tp_keep, null)
                    .setPositiveButton(action, (d, w) -> OfflineQueueService.removeOrCancel(this, job.id))
                    .show();
        });
        dialog.setOnDismissListener(d -> handler.removeCallbacks(update));
        dialog.show();
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v -> {
            OfflineQueueService.setPaused(this, !OfflineQueueService.isPaused());
            handler.removeCallbacks(update);
            update.run();
        });
        update.run();
    }

    private void showSavedDownloads(boolean backToQueue) {
        OfflineStore.list(this, items -> {
            if (isDestroyed() || isFinishing()) return;
            AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(R.string.tp_offline_downloads)
                    .setNegativeButton(R.string.tp_close, null);
            if (!backToQueue && !OfflineQueueService.snapshot().isEmpty())
                dialog.setNeutralButton(R.string.tp_queue, (d, w) -> showOfflineDownloads());
            if (items.isEmpty()) {
                dialog.setMessage(R.string.tp_no_saved_videos);
            } else {
                String[] labels = new String[items.size()];
                for (int i = 0; i < items.size(); i++)
                    labels[i] = items.get(i).item.title + " · " + localDownloadQuality(items.get(i).quality);
                dialog.setItems(labels, (d, which) -> showOfflineItem(items.get(which)));
            }
            dialog.show();
        });
    }

    private void showOfflineItem(@NonNull OfflineStore.Entry entry) {
        new AlertDialog.Builder(this).setTitle(entry.item.title)
                .setMessage(localDownloadQuality(entry.quality)).setNegativeButton(R.string.tp_back, (d, w) -> showOfflineDownloads())
                .setPositiveButton(R.string.tp_play_offline, (d, w) -> {
                    if (isConnectedToCarReceiver()) {
                        Toast.makeText(this, R.string.tp_download_local_only,
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    PlaybackService active = service;
                    if (active != null) active.playOffline(entry);
                    else Toast.makeText(this, "Player is getting ready. Try again.", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton(R.string.tp_remove, (d, w) -> {
                    if (service != null && service.isPlayingOffline(entry)) {
                        Toast.makeText(this, "Close this video before removing it.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    new AlertDialog.Builder(this).setTitle(R.string.tp_remove_offline_copy)
                            .setNegativeButton(R.string.tp_cancel, null)
                            .setPositiveButton(R.string.tp_remove, (confirm, b) ->
                                    OfflineStore.remove(entry, () -> {
                                        if (!isFinishing() && !isDestroyed()) showOfflineDownloads();
                                    })).show();
                }).show();
    }

    private void showPlayerOptions(@NonNull View anchor) {
        if (service == null || service.getCurrentVideo() == null) return;
        ExtractedVideo video = service.getCurrentVideo();
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, R.string.tp_quality);
        menu.getMenu().add(0, 2, 1, R.string.tp_speed);
        menu.getMenu().add(0, 3, 2, R.string.tp_captions);
        menu.getMenu().add(0, 4, 3, R.string.tp_audio_dub);
        if (!isConnectedToCarReceiver() && !service.isPlayingOffline())
            menu.getMenu().add(0, 5, 4, R.string.tp_download_for_offline);
        menu.getMenu().add(0, 6, 5, R.string.tp_offline_downloads);
        menu.getMenu().add(0, 7, 6, service.isAudioOnly() ? R.string.tp_back_to_video : R.string.tp_audio_only);
        if (service.isAudioOnly()) menu.getMenu().add(0, 12, 11, R.string.tp_phone_minimize);
        menu.getMenu().add(0, 8, 7, R.string.tp_mini_player);
        if (!shortsViewer.isActive()) menu.getMenu().add(0, 9, 8, service.isRepeatOne() ? R.string.tp_phone_repeat_off : R.string.tp_phone_repeat);
        if (shortsViewer.isActive() ? shortsViewer.canMove(-1) : service.hasPrevious())
            menu.getMenu().add(0, 10, 9, R.string.tp_phone_previous);
        if (shortsViewer.isActive() ? shortsViewer.canMove(1) : service.hasNext())
            menu.getMenu().add(0, 11, 10, R.string.tp_phone_next);
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1 -> showQualityMenu(anchor);
                case 2 -> showSpeedMenu(anchor);
                case 3 -> showSubtitleDialog();
                case 4 -> showDubDialog();
                case 5 -> showDownloadChoices(video);
                case 6 -> showOfflineDownloads();
                case 7 -> toggleAudioOnly();
                case 8 -> onMiniPlayerClicked();
                case 9 -> service.setRepeatOne(!service.isRepeatOne());
                case 10 -> btnPrev.performClick();
                case 11 -> btnNext.performClick();
                case 12 -> { suppressAutoPip = true; moveTaskToBack(true); }
                default -> { return false; }
            }
            return true;
        });
        menu.show();
    }

    @Nullable
    private String currentCommentVideoId() {
        if (service == null) return null;
        ExtractedVideo video = service.getCurrentVideo();
        if (video == null) return null;
        String id = YouTubeRepository.extractVideoId(video.videoId, video.item.url);
        if (id == null || !id.matches("[A-Za-z0-9_-]{11}")) return null;
        String pending = service.getPendingUrl();
        if (pending != null && !id.equals(VideoItem.extractVideoId(pending))) return null;
        return id;
    }

    private void closeVideoComments() {
        if (commentsDialog != null) commentsDialog.dismiss();
    }

    private boolean canDockPlayer() {
        return !fullscreen && !isInPictureInPictureMode()
                && isWideLayout(getResources().getConfiguration());
    }

    private void sizePlayerDock() {
        Configuration config = getResources().getConfiguration();
        int widthDp = Math.max(300, Math.min(390, Math.round(config.screenWidthDp * 0.31f)));
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams)
                playerCommentsDock.getLayoutParams();
        params.width = dockDp(widthDp);
        params.height = computeNonFullscreenPlayerHeightPx();
        params.setMarginStart(dockDp(12));
        params.setMarginEnd(dockDp(12));
        playerCommentsDock.setLayoutParams(params);
    }

    private int dockDp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void closeQueueDock() {
        if (queueDockView == null) return;
        playerCommentsDock.removeView(queueDockView);
        queueDockView = null;
        playerCommentsDock.setVisibility(View.GONE);
    }

    private void showQueueDock() {
        if (!canDockPlayer() || service == null || service.getCurrentVideo() == null
                || service.isAudioOnly() || queueDockView != null) return;
        closeVideoComments();
        sizePlayerDock();
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dockDp(16), dockDp(10), dockDp(16), dockDp(10));
        panel.setBackgroundResource(R.drawable.tp_comments_dock_surface);
        ViewCompat.setAccessibilityPaneTitle(panel, getString(R.string.tp_play_queue));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView heading = new TextView(this);
        heading.setText(R.string.tp_play_queue);
        heading.setTextSize(18);
        heading.setTypeface(heading.getTypeface(), android.graphics.Typeface.BOLD);
        heading.setTextColor(ContextCompat.getColor(this, R.color.tp_text_primary));
        header.addView(heading, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        MaterialButton close = new MaterialButton(this, null,
                android.R.attr.borderlessButtonStyle);
        close.setText(R.string.tp_comments_close);
        close.setAllCaps(false);
        close.setMinHeight(dockDp(48));
        close.setOnClickListener(v -> {
            closeQueueDock();
            btnPlayerQueue.requestFocus();
        });
        header.addView(close);
        panel.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setNestedScrollingEnabled(false);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        List<VideoItem> queue = new ArrayList<>(service.getQueue());
        int previewCount = Math.min(20, queue.size());
        if (previewCount == 0) {
            TextView empty = new TextView(this);
            empty.setText(R.string.tp_browse_queue_phone);
            empty.setTextColor(ContextCompat.getColor(this, R.color.tp_text_secondary));
            empty.setPadding(0, dockDp(12), 0, 0);
            rows.addView(empty);
        }
        for (int position = 0; position < previewCount; position++) {
            TextView row = new TextView(this);
            row.setText((position + 1) + ". " + queue.get(position).title);
            row.setTextColor(ContextCompat.getColor(this, R.color.tp_text_primary));
            row.setMaxLines(2);
            row.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.setPadding(0, dockDp(9), 0, dockDp(9));
            rows.addView(row);
        }
        scroll.addView(rows);
        panel.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        MaterialButton browse = new MaterialButton(this, null,
                android.R.attr.borderlessButtonStyle);
        browse.setText(queue.isEmpty() ? R.string.tp_queue_browse_action : R.string.tp_queue_open_action);
        browse.setAllCaps(false);
        browse.setMinHeight(dockDp(48));
        browse.setOnClickListener(v -> {
            closeQueueDock();
            openGuestHomeTab(queue.isEmpty() ? TAB_HOME : TAB_QUEUE);
            if (mainAppBar != null) mainAppBar.setExpanded(false, true);
        });
        panel.addView(browse, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        queueDockView = panel;
        playerCommentsDock.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        playerCommentsDock.setVisibility(View.VISIBLE);
    }

    private void showVideoComments() {
        String id = currentCommentVideoId();
        if (id == null || isFinishing() || isDestroyed() || isInPictureInPictureMode()) return;
        if (commentsDialog != null) return;
        boolean docked = canDockPlayer();
        if (docked) {
            closeQueueDock();
            sizePlayerDock();
        }
        commentsDialog = new VideoCommentsDialog(this, id, this::currentCommentVideoId,
                docked ? playerCommentsDock : null, closed -> {
            if (commentsDialog == closed) commentsDialog = null;
        });
        commentsDialog.show();
    }

    private void showPlayingTitleMenu(@NonNull View anchor) {
        if (service == null) return;
        ExtractedVideo video = service.getCurrentVideo();
        String url = video != null ? video.item.url : service.getPendingUrl();
        if (url == null) return;
        String id = video != null && video.videoId != null
                ? video.videoId : VideoItem.extractVideoId(url);
        PopupMenu menu = new PopupMenu(this, anchor);
        addCopyActions(menu, id, url);
        if (video != null) {
            menu.getMenu().add(R.string.tp_add_to_playlist).setOnMenuItemClickListener(item -> {
                showAddToPlaylistDialog(video.item);
                return true;
            });
            if (isDownloadReady(video)) {
                menu.getMenu().add(R.string.tp_download_for_offline).setOnMenuItemClickListener(item -> {
                    showDownloadChoices(video);
                    return true;
                });
            }
        }
        if (currentCommentVideoId() != null) {
            menu.getMenu().add(R.string.tp_comments).setOnMenuItemClickListener(item -> {
                showVideoComments();
                return true;
            });
        }
        menu.getMenu().add(R.string.tp_refresh_video).setOnMenuItemClickListener(item -> {
            reloadCurrentVideo();
            return true;
        });
        menu.show();
    }

    private void addCopyActions(@NonNull PopupMenu menu, @Nullable String id, @NonNull String url) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{11}")) return;
        String link = url.contains("/shorts/") ? "https://www.youtube.com/shorts/" + id
                : url.contains("/live/") ? "https://www.youtube.com/live/" + id
                : "https://www.youtube.com/watch?v=" + id;
        menu.getMenu().add(R.string.tp_copy_video_link).setOnMenuItemClickListener(item -> {
            copyVideoUrl(link);
            return true;
        });
        menu.getMenu().add(R.string.tp_copy_video_id).setOnMenuItemClickListener(item -> {
            copyVideoId(id);
            return true;
        });
    }

    private void copyVideoId(@NonNull String videoId) {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("YouTube Video ID", videoId));
        }
        Toast.makeText(this, R.string.tp_copied_video_id, Toast.LENGTH_SHORT).show();
    }

    private void copyVideoUrl(@NonNull String videoUrl) {
        lastDismissedClipboardUrl = videoUrl;
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("YouTube Video URL", videoUrl));
        }
        Toast.makeText(this, R.string.tp_copied_video_link, Toast.LENGTH_SHORT).show();
    }

    private void confirmClearQueue() {
        List<VideoItem> current = service != null
                ? service.getQueue()
                : (getApplication() instanceof TubePocketApp app
                        ? app.getQueueStore().getAll() : List.of());
        if (current.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle(R.string.tp_clear_queue)
                .setMessage(getString(R.string.tp_clear_queue_confirm, current.size()))
                .setPositiveButton(R.string.tp_clear_all, (d, w) -> {
                    if (service != null) {
                        service.clearQueue();
                    } else if (getApplication() instanceof TubePocketApp app) {
                        app.getQueueStore().clear();
                    }
                    refreshList();
                    Toast.makeText(this, "Queue cleared", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.tp_cancel, null)
                .show();
    }

    private void confirmDeleteActiveLocalPlaylist() {
        if (activeLocalPlaylistId == null || !(getApplication() instanceof TubePocketApp app)) return;
        String title = activePlaylistTitle != null ? activePlaylistTitle : "this playlist";
        new AlertDialog.Builder(this)
                .setTitle(R.string.tp_delete_playlist)
                .setMessage(getString(R.string.tp_delete_playlist_confirm, title))
                .setPositiveButton(R.string.tp_delete, (d, w) -> {
                    app.getLocalPlaylistStore().deletePlaylist(activeLocalPlaylistId);
                    activeLocalPlaylistId = null;
                    activePlaylistVideos = null;
                    activePlaylistTitle = null;
                    refreshList();
                    Toast.makeText(this, "Playlist deleted", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.tp_cancel, null)
                .show();
    }

    private void showVideoActionsDialog(@NonNull VideoItem item) {
        String videoId = item.extractVideoId();
        boolean inQueueTab = selectedTab == TAB_QUEUE;
        boolean inLocalPlaylist = selectedTab == TAB_PLAYLISTS && activeLocalPlaylistId != null;
        CarRemoteClient.HostPort savedCar = getSavedCarHostPort();
        String carName = savedCar != null
                ? getSharedPreferences(PREFS_UI, MODE_PRIVATE).getString(KEY_CAR_NAME, savedCar.host)
                : null;

        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        labels.add("Add to Playlist…");
        actions.add(() -> showAddToPlaylistDialog(item));

        if (inLocalPlaylist) {
            labels.add("Remove from Playlist");
            actions.add(() -> {
                if (getApplication() instanceof TubePocketApp app
                        && app.getLocalPlaylistStore().removeVideo(activeLocalPlaylistId, item)) {
                    activePlaylistVideos = new ArrayList<>(
                            app.getLocalPlaylistStore().getVideos(activeLocalPlaylistId));
                    Toast.makeText(this, "Removed from playlist", Toast.LENGTH_SHORT).show();
                    refreshList();
                }
            });
        }

        if (inQueueTab) {
            labels.add("Remove from Queue");
            actions.add(() -> {
                removeQueueVideoItem(item);
                refreshList();
            });
        } else {
            labels.add("Add to Queue");
            actions.add(() -> {
                enqueueVideoItem(item);
                refreshList();
            });
        }

        if (videoId != null && !videoId.isEmpty()) {
            labels.add("Copy Video ID (" + videoId + ")");
            actions.add(() -> copyVideoId(videoId));
        }

        labels.add("Copy Video URL");
        actions.add(() -> copyVideoUrl(item.url));

        if (savedCar != null) {
            labels.add("Play on " + carName);
            actions.add(() -> sendPlayToCar(savedCar, item.url));
            labels.add("Add to " + carName + " queue");
            actions.add(() -> sendQueueToCar(savedCar, item));
        }
        labels.add("TubePocket remote setup…");
        actions.add(this::showCarAndShareDialog);

        new AlertDialog.Builder(this)
                .setTitle(item.title)
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .setNegativeButton(R.string.tp_cancel, null)
                .show();
    }

    private void showAddToPlaylistDialog(@NonNull VideoItem item) {
        if (!(getApplication() instanceof TubePocketApp app)) return;
        LocalPlaylistStore localStore = app.getLocalPlaylistStore();
        List<PlaylistItem> localPlaylists = localStore.getPlaylistSummaries();

        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        labels.add("+ New Local Playlist…");
        actions.add(() -> showCreateLocalPlaylistDialog(item));

        for (PlaylistItem pl : localPlaylists) {
            labels.add("Local: " + pl.title + " (" + pl.itemCount + ")");
            actions.add(() -> {
                boolean added = localStore.addVideo(pl.id, item);
                if (pl.id.equals(activeLocalPlaylistId)) {
                    activePlaylistVideos = new ArrayList<>(localStore.getVideos(pl.id));
                }
                Toast.makeText(this,
                        added ? "Added to " + pl.title : "Already in " + pl.title,
                        Toast.LENGTH_SHORT).show();
                if (selectedTab == TAB_PLAYLISTS) refreshList();
            });
        }

        String videoId = item.extractVideoId();
        if (oAuthStore.isSignedIn() && videoId != null && !videoId.isEmpty()) {
            for (PlaylistItem pl : myPlaylists) {
                if ("LL".equalsIgnoreCase(pl.id) || "HL".equalsIgnoreCase(pl.id)) continue;
                labels.add("YouTube: " + pl.title);
                actions.add(() -> {
                    Toast.makeText(this, "Adding to " + pl.title + "…", Toast.LENGTH_SHORT).show();
                    YouTubeAccountApi.addVideoToCookiePlaylist(
                            oAuthStore, pl.id, videoId, new YouTubeAccountApi.Callback<>() {
                                @Override
                                public void onSuccess(@NonNull Boolean result) {
                                    Toast.makeText(MainActivity.this,
                                            "Added to YouTube playlist: " + pl.title,
                                            Toast.LENGTH_SHORT).show();
                                    if (activeRemotePlaylist != null
                                            && pl.id.equals(activeRemotePlaylist.id)) {
                                        openAccountPlaylist(activeRemotePlaylist);
                                    }
                                }

                                @Override
                                public void onError(@NonNull Throwable error) {
                                    Toast.makeText(MainActivity.this,
                                            "Failed: " + error.getMessage(),
                                            Toast.LENGTH_LONG).show();
                                }
                            });
                });
            }
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.tp_add_to_playlist)
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .setNegativeButton(R.string.tp_cancel, null)
                .show();
    }

    private void showCreateLocalPlaylistDialog(@NonNull VideoItem initialVideo) {
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, pad / 2);

        EditText input = new EditText(this);
        input.setHint(R.string.tp_playlist_name);
        input.setSingleLine(true);
        box.addView(input);

        new AlertDialog.Builder(this)
                .setTitle(R.string.tp_new_local_playlist)
                .setView(box)
                .setPositiveButton(R.string.tp_create_and_add, (d, w) -> {
                    if (!(getApplication() instanceof TubePocketApp app)) return;
                    String title = input.getText() != null ? input.getText().toString().trim() : "";
                    if (title.isEmpty()) title = "My Playlist";
                    PlaylistItem created = app.getLocalPlaylistStore()
                            .createPlaylist(title, initialVideo);
                    Toast.makeText(this, "Added to " + created.title, Toast.LENGTH_SHORT).show();
                    if (selectedTab == TAB_PLAYLISTS) refreshList();
                })
                .setNegativeButton(R.string.tp_cancel, null)
                .show();
    }

    private void hideKeyboard() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) {
            imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
    }
}
