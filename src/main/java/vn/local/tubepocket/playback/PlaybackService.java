package vn.local.tubepocket.playback;

import android.app.PendingIntent;
import android.app.Notification;
import android.content.Context;

import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaNotification;
import androidx.media3.session.CommandButton;
import com.google.common.collect.ImmutableList;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Binder;
import android.os.IBinder;
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.dash.manifest.DashManifest;
import androidx.media3.exoplayer.dash.manifest.DashManifestParser;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager;
import androidx.media3.exoplayer.source.preload.PreloadException;
import androidx.media3.exoplayer.source.preload.PreloadManagerListener;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;
import androidx.media3.extractor.text.SubtitleExtractor;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.services.youtube.ItagItem;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CopyOnWriteArraySet;

import vn.local.tubepocket.TubePocketApp;
import vn.local.tubepocket.data.QueueStore;
import vn.local.tubepocket.data.VideoItem;
import vn.local.tubepocket.extractor.ExtractedVideo;
import vn.local.tubepocket.extractor.OkHttpDownloader;
import vn.local.tubepocket.extractor.YouTubeRepository;
import vn.local.tubepocket.share.CarReceiverServer;
import vn.local.tubepocket.ui.MainActivity;

@OptIn(markerClass = UnstableApi.class)
public final class PlaybackService extends MediaSessionService {
    public interface StateListener {
        void onPlaybackStateUpdated();
    }

    public interface RemoteUiActionHandler {
        boolean isReceiverFullscreen();
        void onRemoteToggleFullscreen();
        void onRemoteToggleMiniPlayer();
    }

    private static final String TAG = "TubePocket";
    public static final String PREFS_UI = "tubepocket_ui";
    public static final String KEY_CC_ENABLED = "cc_enabled";
    public static final String KEY_CC_LANG = "cc_lang";
    public static final String KEY_PREF_QUALITY_HEIGHT = "preferred_quality_height";
    public static final String KEY_PREF_QUALITY_HIGH_FPS = "preferred_quality_high_fps";
    public static final String KEY_PREF_QUALITY_LABEL = "preferred_quality_label";
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static volatile PlaybackService activeInstance;

    private final IBinder localBinder = new LocalBinder();
    private final CopyOnWriteArraySet<StateListener> listeners = new CopyOnWriteArraySet<>();
    private final List<VideoItem> queue = new ArrayList<>();
    private boolean queueOnly;
    private boolean shortClipMode;
    private static final long SHORT_PREPARATION_TTL_MS = 60_000L;

    private static final class PreparedShort {
        final ExtractedVideo video;
        final long preparedAt = android.os.SystemClock.elapsedRealtime();
        @Nullable MediaSource source;
        int qualityIndex;
        PreparedShort(ExtractedVideo video) { this.video = video; }
    }

    private final ArrayList<String> upcomingShorts = new ArrayList<>(2);
    private final HashSet<String> attemptedShorts = new HashSet<>(2);
    private final LinkedHashMap<String, PreparedShort> preparedShorts = new LinkedHashMap<>(2);
    @Nullable private String preparingShortUrl;
    @Nullable private YouTubeRepository.Callback<ExtractedVideo> preparingShortWaiter;
    @Nullable private PreparedShort shortBeingOpened;
    @Nullable private DefaultPreloadManager shortsPreloader;
    @Nullable private MediaSource adoptedShortSource;
    private int shortsPreloadRank;
    private boolean shortsUiResumed;

    public void setShortsUiResumed(boolean resumed) {
        if (shortsUiResumed == resumed) return;
        shortsUiResumed = resumed;
        if (!resumed) releaseSpeculativeShortSamples();
    }

    private void releaseSpeculativeShortSamples() {
        // Keep resolved metadata for nearby swipes. Never remove the currently adopted source here.
        for (PreparedShort entry : preparedShorts.values()) discardBufferedShort(entry);
    }

    private void bufferShort(@NonNull PreparedShort entry, int depth) {
        ExtractedVideo video = entry.video;
        if (shortsPreloader == null || video.item.durationSeconds <= 0
                || video.videoQualities.isEmpty() || audioOnly || video.ageRestricted) return;
        entry.qualityIndex = resolveInitialQualityIndex(video);
        var audio = video.audioTracks.isEmpty() ? null : video.audioTracks.get(0);
        entry.source = buildVideoSource(video, entry.qualityIndex, audio, null);
        shortsPreloader.add(entry.source, ++shortsPreloadRank);
        shortsPreloader.invalidate();
        Log.d("TPShorts", "Started bounded preload " + depth + "/2");
    }

    private void discardBufferedShort(@Nullable PreparedShort entry) {
        if (shortsPreloader != null && entry != null && entry.source != null) {
            shortsPreloader.remove(entry.source.getMediaItem());
            entry.source = null;
        }
    }

    private void clearShortBuffer() {
        upcomingShorts.clear();
        attemptedShorts.clear();
        for (PreparedShort entry : preparedShorts.values()) discardBufferedShort(entry);
        preparedShorts.clear();
        discardBufferedShort(shortBeingOpened);
        shortBeingOpened = null;
    }

    private void clearAdoptedShortSource() {
        if (shortsPreloader != null && adoptedShortSource != null) {
            shortsPreloader.remove(adoptedShortSource.getMediaItem());
        }
        adoptedShortSource = null;
    }

    /** Keep only the next two clips; resolve them in order, one request at a time. */
    public void prepareUpcomingShorts(@Nullable String next, @Nullable String following) {
        if (!shortsUiResumed || !shortClipMode || audioOnly) return;
        if (!(upcomingShorts.isEmpty() ? next == null
                : upcomingShorts.get(0).equals(next) && (upcomingShorts.size() == 1
                        ? following == null : upcomingShorts.get(1).equals(following)))) {
            upcomingShorts.clear();
            if (next != null) upcomingShorts.add(next);
            if (following != null && !following.equals(next)) upcomingShorts.add(following);
            attemptedShorts.retainAll(upcomingShorts);
            var entries = preparedShorts.entrySet().iterator();
            while (entries.hasNext()) {
                var entry = entries.next();
                if (!upcomingShorts.contains(entry.getKey())) {
                    discardBufferedShort(entry.getValue());
                    entries.remove();
                }
            }
        }
        prepareAvailableShort();
    }

    private void prepareAvailableShort() {
        if (!shortsUiResumed || !shortClipMode || audioOnly || loading || preparingShortUrl != null
                || player == null || !player.isPlaying() || !maySpeculateOnNetwork()
                || player.getPlaybackState() != Player.STATE_READY) return;
        for (String url : upcomingShorts) {
            if (attemptedShorts.add(url)) {
                resolveUpcomingShort(url);
                return;
            }
        }
    }

    private void resolveUpcomingShort(@NonNull String url) {
        preparingShortUrl = url;
        YouTubeRepository.loadVideo(url, new YouTubeRepository.Callback<>() {
            @Override public void onSuccess(@NonNull ExtractedVideo result) {
                var waiter = preparingShortWaiter;
                preparingShortWaiter = null;
                preparingShortUrl = null;
                if (waiter != null) {
                    waiter.onSuccess(result);
                } else if (shortClipMode && !audioOnly && upcomingShorts.contains(url)
                        && !url.equals(pendingUrl)) {
                    var entry = new PreparedShort(result);
                    preparedShorts.put(url, entry);
                    if (shortsUiResumed && player != null && player.isPlaying() && maySpeculateOnNetwork()) {
                        bufferShort(entry, upcomingShorts.indexOf(url) + 1);
                    }
                    prepareAvailableShort();
                } else {
                    prepareAvailableShort();
                }
            }

            @Override public void onError(@NonNull Throwable error) {
                var waiter = preparingShortWaiter;
                preparingShortWaiter = null;
                preparingShortUrl = null;
                if (waiter != null && url.equals(pendingUrl) && loading) {
                    YouTubeRepository.loadVideo(url, waiter);
                } else {
                    prepareAvailableShort();
                }
            }
        });
    }
    private boolean currentVideoFromShorts;
    private final Deque<VideoItem> previousStack = new ArrayDeque<>();

    private ExoPlayer player;
    private final android.os.Handler playbackDiagnosticHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean reportedBufferWait;
    private final Runnable noteBufferingWait = () -> {
        if (player != null && player.getPlaybackState() == Player.STATE_BUFFERING && player.getPlayWhenReady()) {
            reportedBufferWait = true;
            PlaybackDiagnostics.record(this, "Waiting for the stream (at least 5 seconds)");
        }
    };

    private void noteBufferingState(int state, boolean wantsPlayback) {
        playbackDiagnosticHandler.removeCallbacks(noteBufferingWait);
        if (state == Player.STATE_BUFFERING && wantsPlayback) {
            if (!reportedBufferWait) playbackDiagnosticHandler.postDelayed(noteBufferingWait, 5_000L);
        } else if (reportedBufferWait) {
            reportedBufferWait = false;
            if (state == Player.STATE_READY && wantsPlayback) {
                PlaybackDiagnostics.record(this, "Stream ready again");
            }
        }
    }
    private MediaSession mediaSession;
    private DataSource.Factory dataSourceFactory;
    private DataSource.Factory subtitleDataSourceFactory;
    private FloatingPlayerOverlay floatingOverlay;

    @Nullable private ExtractedVideo currentVideo;
    @Nullable private OfflineStore.Entry offlineEntry;
    @Nullable private String pendingUrl;
    @Nullable private String errorMessage;
    @Nullable private String activeSubtitleUrl;
    @Nullable private String activeSubtitleLabel;
    @Nullable private String activeSubtitleLangTag;
    private int currentQualityIndex;
    private int currentAudioTrackIndex;
    private boolean audioOnly;
    private boolean loading;
    private boolean repeatOne;
    private boolean tempFastForward;
    private boolean skipPushPreviousOnce;
    private float playbackSpeed = 1.0f;
    private int loadSerial;
    private int frameRequest = -1;
    private long requestStarted;
    private long lookupReady;
    private int backgroundPausedLoadSerial = -1;
    private boolean startedForUse;
    @Nullable private NetworkBufferMonitor bufferNetwork;
    private boolean retriedAfterError;
    @Nullable private CarReceiverServer carReceiverServer;
    @Nullable private volatile RemoteUiActionHandler remoteUiActionHandler;
    @Nullable private QueueStore queueStore;

    public final class LocalBinder extends Binder {
        @NonNull
        public PlaybackService getService() {
            return PlaybackService.this;
        }
    }

    @Nullable
    public static PlaybackService getActiveInstance() {
        return activeInstance;
    }

    private static final String UI_PLAYBACK_PREFS = "playback_options";
    private static final String LOCKSCREEN_CONTROLS_KEY = "lockscreen_controls";

    public static boolean showsLockscreenControls(@NonNull Context context) {
        return context.getSharedPreferences(UI_PLAYBACK_PREFS, Context.MODE_PRIVATE)
                .getBoolean(LOCKSCREEN_CONTROLS_KEY, false);
    }

    public static void setShowsLockscreenControls(@NonNull Context context, boolean enabled) {
        context.getSharedPreferences(UI_PLAYBACK_PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(LOCKSCREEN_CONTROLS_KEY, enabled).apply();
        PlaybackService active = getActiveInstance();
        if (active != null) active.refreshLockscreenNotification();
    }

    private void refreshLockscreenNotification() {
        if (mediaSession == null || player == null || player.getCurrentMediaItem() == null) return;
        triggerNotificationUpdate();
    }

    private void applyLockscreenVisibility(@NonNull MediaNotification mediaNotification) {
        mediaNotification.notification.visibility = showsLockscreenControls(this)
                ? Notification.VISIBILITY_PUBLIC : Notification.VISIBILITY_SECRET;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        if (getApplication() instanceof TubePocketApp app) {
            queueStore = app.getQueueStore();
            queue.clear();
            queue.addAll(queueStore.getAll());
        }

        OkHttpDataSource.Factory okHttpFactory = new OkHttpDataSource.Factory(
                OkHttpDownloader.getInstance().getClient())
                .setUserAgent(YoutubeParsingHelper.getVisionOsUserAgent(Localization.DEFAULT));
        dataSourceFactory = new YouTubeRangeDataSource.Factory(okHttpFactory);
        subtitleDataSourceFactory = new OkHttpDataSource.Factory(
                OkHttpDownloader.getInstance().getClient())
                .setUserAgent(WEB_UA);

        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build();

        NetworkBufferMonitor network = new NetworkBufferMonitor(this, limited -> {
            if (limited) releaseSpeculativeShortSamples();
        });
        bufferNetwork = network;
        NetworkLoadControl loadControl = new NetworkLoadControl(network::isLimited);

        DefaultPreloadManager.Builder preloadBuilder = new DefaultPreloadManager.Builder(this,
                index -> index > 0
                        ? DefaultPreloadManager.PreloadStatus.specifiedRangeLoaded(1_000L)
                        : DefaultPreloadManager.PreloadStatus.PRELOAD_STATUS_NOT_PRELOADED)
                .setLoadControl(loadControl)
                .setDataSourceFactory(dataSourceFactory);
        shortsPreloader = preloadBuilder.build();
        shortsPreloader.addListener(new PreloadManagerListener() {
            @Override public void onCompleted(@NonNull MediaItem item) {
                for (var entry : preparedShorts.entrySet()) {
                    MediaSource source = entry.getValue().source;
                    if (source != null && item.equals(source.getMediaItem())) {
                        Log.d("TPShorts", "Short startup buffer ready "
                                + (upcomingShorts.indexOf(entry.getKey()) + 1) + "/2");
                        break;
                    }
                }
            }

            @Override public void onError(@NonNull PreloadException error) {
                for (PreparedShort entry : preparedShorts.values()) {
                    if (entry.source != null && error.mediaItem.equals(entry.source.getMediaItem())) {
                        discardBufferedShort(entry);
                        break;
                    }
                }
            }
        });

        player = preloadBuilder.buildExoPlayer(new ExoPlayer.Builder(this)
                .setSeekBackIncrementMs(10_000L)
                .setSeekForwardIncrementMs(10_000L)
                .setLoadControl(loadControl)
                .setAudioAttributes(audioAttributes, true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK));

        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                noteBufferingState(playbackState, player != null && player.getPlayWhenReady());
                if (playbackState == Player.STATE_ENDED && !loading && !repeatOne && !shortClipMode && offlineEntry == null) {
                    if (!playNextInQueue() && player != null) {
                        PlaybackDiagnostics.record(PlaybackService.this, queueOnly ? "Queue finished" : "Video ended");
                        if (queueOnly) player.pause();
                    }
                }
                notifyListeners();
            }

            @Override
            public void onPlayWhenReadyChanged(boolean wantsPlayback, int reason) {
                if (player != null) noteBufferingState(player.getPlaybackState(), wantsPlayback);
                if (wantsPlayback) {
                    PlaybackDiagnostics.record(PlaybackService.this, "Play requested");
                    return;
                }
                String detail = switch (reason) {
                    case Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "Another app or Android took audio focus";
                    case Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "Headphones or other audio output disconnected";
                    case Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "Remote playback control requested pause";
                    case Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "Playback ended";
                    case Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "Android held playback for too long";
                    default -> "A player control requested pause";
                };
                PlaybackDiagnostics.record(PlaybackService.this, detail);
            }

            @Override
            public void onPlaybackSuppressionReasonChanged(int reason) {
                switch (reason) {
                    case Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS ->
                            PlaybackDiagnostics.record(PlaybackService.this, "Android temporarily held playback for another audio source");
                    case Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_ROUTE,
                         Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT ->
                            PlaybackDiagnostics.record(PlaybackService.this, "Android held playback until a usable audio output is available");
                    default -> { }
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (!isPlaying && !loading && player != null && !player.getPlayWhenReady()) {
                    releaseSpeculativeShortSamples();
                }
                notifyListeners();
            }

            @Override
            public void onRenderedFirstFrame() {
                if (frameRequest != loadSerial || player == null) return;
                frameRequest = -1;
                long now = android.os.SystemClock.elapsedRealtime();
                androidx.media3.common.Format format = player.getVideoFormat();
                Log.i(TAG, "Phone timing lookup=" + (lookupReady - requestStarted)
                        + " first=" + (now - requestStarted)
                        + " process=" + (now - android.os.Process.getStartElapsedRealtime()));
                if (format != null) Log.i(TAG, "Phone decoded height=" + format.height
                        + " fps=" + format.frameRate);
            }

            @Override
            public void onVideoSizeChanged(@NonNull VideoSize videoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    notifyListeners();
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                PlaybackDiagnostics.record(PlaybackService.this, "Player error: " + error.getErrorCodeName());
                Log.e(TAG, "ExoPlayer error: " + error.getMessage(), error);
                final boolean wantsPlayback = player != null && player.getPlayWhenReady();
                if (activeSubtitleUrl != null && currentVideo != null && player != null) {
                    Log.w(TAG, "Subtitle failed, retrying video without captions");
                    activeSubtitleUrl = null;
                    activeSubtitleLabel = null;
                    activeSubtitleLangTag = null;
                    applyTrackPreferences(!audioOnly, audioOnly);
                    prepareCurrentSource(Math.max(0L, player.getCurrentPosition()), wantsPlayback);
                    notifyListeners();
                    return;
                }
                if (!retriedAfterError && currentVideo != null && offlineEntry == null) {
                    retriedAfterError = true;
                    long retryPosition = player != null ? player.getCurrentPosition() : 0L;
                    loadAndPlayWithStateInternal(currentVideo.item.url, retryPosition, wantsPlayback,
                            null, null, null, true);
                    return;
                }
                Throwable cause = error;
                while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
                if (cause instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException http
                        && http.responseCode == 403) {
                    errorMessage = "The stream was refused (HTTP 403). Try a different quality or video.";
                } else {
                    errorMessage = "Playback failed: " + (error.getMessage() != null ? error.getMessage() : "Stream error");
                }
                notifyListeners();
            }
        });

        Intent openIntent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent sessionActivity = PendingIntent.getActivity(
                this,
                100,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        mediaSession = new MediaSession.Builder(this, player)
                .setSessionActivity(sessionActivity)
                .build();
        DefaultMediaNotificationProvider delegate = new DefaultMediaNotificationProvider.Builder(this).build();
        setMediaNotificationProvider(new MediaNotification.Provider() {
            @Override
            public MediaNotification createNotification(MediaSession session,
                    ImmutableList<CommandButton> buttons, MediaNotification.ActionFactory factory,
                    MediaNotification.Provider.Callback callback) {
                MediaNotification initial = delegate.createNotification(session, buttons, factory,
                        updated -> {
                            applyLockscreenVisibility(updated);
                            callback.onNotificationChanged(updated);
                        });
                applyLockscreenVisibility(initial);
                return initial;
            }

            @Override
            public MediaNotification.Provider.NotificationChannelInfo getNotificationChannelInfo() {
                return delegate.getNotificationChannelInfo();
            }

            @Override
            public boolean handleCustomCommand(MediaSession session, String action,
                                               android.os.Bundle extras) {
                return delegate.handleCustomCommand(session, action, extras);
            }
        });
        addSession(mediaSession);

        floatingOverlay = new FloatingPlayerOverlay(this, new FloatingPlayerOverlay.Callbacks() {
            @Override
            public void onExpandRequested() {
                exitFloatingMiniPlayer(true);
            }

            @Override
            public void onAudioOnlyToggled(boolean enableAudioOnly) {
                setAudioOnlyMode(enableAudioOnly);
            }

            @Override
            public void onCloseRequested() {
                exitFloatingMiniPlayer(false);
                if (player != null) {
                    player.pause();
                }
                stopForeground(STOP_FOREGROUND_REMOVE);
                if (!isCarReceiverActive()) stopStartedService();
            }
        });
    }

    @Nullable
    @Override
    public MediaSession onGetSession(@NonNull MediaSession.ControllerInfo controllerInfo) {
        return mediaSession;
    }

    @Nullable
    @Override
    public IBinder onBind(@Nullable Intent intent) {
        if (intent != null && MediaSessionService.SERVICE_INTERFACE.equals(intent.getAction())) {
            return super.onBind(intent);
        }
        return localBinder;
    }

    // Browsing binds only; explicit playback or the user's receiver keeps the service past unbind.
    private void retainForPlaybackOrReceiver() {
        if (startedForUse) return;
        try {
            startedForUse = startService(new Intent(this, PlaybackService.class)) != null;
        } catch (IllegalStateException | SecurityException error) {
            // The system can restrict a background start. Active bindings and Media3 still work.
            Log.d(TAG, "Playback service start restricted by Android");
        }
    }

    private void stopStartedService() {
        startedForUse = false;
        stopSelf();
    }

    /** Pause hidden ordinary video without discarding position, queue, or the current item. */
    public void pauseHiddenLocalVideo() {
        if (audioOnly || isFloatingMiniPlayerActive() || isCarReceiverActive()) return;
        if (loading) backgroundPausedLoadSerial = loadSerial;
        if (player != null && player.getPlayWhenReady()) player.pause();
    }

    /** Explicit playback works on any transport; only speculative requests use this policy. */
    public boolean maySpeculateOnNetwork() {
        NetworkBufferMonitor network = bufferNetwork;
        return network != null && !network.isLimited();
    }

    public void addListener(@NonNull StateListener listener) {
        listeners.add(listener);
    }

    public void removeListener(@NonNull StateListener listener) {
        listeners.remove(listener);
    }

    private void notifyListeners() {
        for (StateListener listener : listeners) {
            listener.onPlaybackStateUpdated();
        }
    }

    @NonNull
    public ExoPlayer getPlayer() {
        return player;
    }

    @Nullable
    public ExtractedVideo getCurrentVideo() {
        return currentVideo;
    }

    @Nullable
    public String getPendingUrl() {
        return pendingUrl;
    }

    @Nullable
    public String getErrorMessage() {
        return errorMessage;
    }

    public int getCurrentQualityIndex() {
        return currentQualityIndex;
    }

    public int getCurrentAudioTrackIndex() {
        return currentAudioTrackIndex;
    }

    @Nullable
    public ExtractedVideo.AudioTrackOption getActiveAudioTrack() {
        if (currentVideo == null || currentVideo.audioTracks.isEmpty()) return null;
        int idx = Math.max(0, Math.min(currentAudioTrackIndex, currentVideo.audioTracks.size() - 1));
        return currentVideo.audioTracks.get(idx);
    }

    public boolean isAudioOnly() {
        return audioOnly;
    }

    public boolean isLoading() {
        return loading;
    }

    public boolean isFloatingMiniPlayerActive() {
        return floatingOverlay != null && floatingOverlay.isShowing();
    }

    public void setRemoteUiActionHandler(@Nullable RemoteUiActionHandler handler) {
        this.remoteUiActionHandler = handler;
    }

    public boolean isReceiverFullscreen() {
        RemoteUiActionHandler h = this.remoteUiActionHandler;
        return h != null && h.isReceiverFullscreen();
    }

    public boolean toggleReceiverFullscreen() {
        RemoteUiActionHandler h = this.remoteUiActionHandler;
        if (h == null) return false;
        h.onRemoteToggleFullscreen();
        notifyListeners();
        return true;
    }

    public boolean toggleReceiverMiniPlayer() {
        if (isFloatingMiniPlayerActive()) {
            exitFloatingMiniPlayer(true);
            return true;
        }
        RemoteUiActionHandler h = this.remoteUiActionHandler;
        if (h != null) {
            h.onRemoteToggleMiniPlayer();
            return true;
        }
        if (currentVideo != null && Settings.canDrawOverlays(this)) {
            return enterFloatingMiniPlayer();
        }
        return false;
    }

    public boolean isCarReceiverActive() {
        return carReceiverServer != null && carReceiverServer.isRunning();
    }

    public int getCarReceiverPort() {
        return carReceiverServer != null ? carReceiverServer.getPort() : -1;
    }

    public int startCarReceiver() {
        if (carReceiverServer != null && carReceiverServer.isRunning()) {
            return carReceiverServer.getPort();
        }
        try {
            CarReceiverServer server = new CarReceiverServer(this);
            int port = server.start();
            carReceiverServer = server;
            retainForPlaybackOrReceiver();
            notifyListeners();
            return port;
        } catch (Throwable e) {
            Log.w(TAG, "Unable to start CarReceiverServer", e);
            carReceiverServer = null;
            return -1;
        }
    }

    public void stopCarReceiver() {
        if (carReceiverServer != null) {
            carReceiverServer.stop();
            carReceiverServer = null;
            if (startedForUse && currentVideo == null && !loading && !isFloatingMiniPlayerActive()) {
                stopStartedService();
            }
            notifyListeners();
        }
    }

    public float getPlaybackSpeed() {
        return playbackSpeed;
    }

    public boolean isRepeatOne() {
        return repeatOne;
    }

    public void setRepeatOne(boolean enabled) {
        repeatOne = enabled;
        if (player != null) {
            player.setRepeatMode((enabled || shortClipMode) ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        }
        notifyListeners();
    }

    public void setTemporaryFastForward(boolean active) {
        if (tempFastForward == active) return;
        tempFastForward = active;
        if (player != null) {
            player.setPlaybackParameters(new PlaybackParameters(active ? 2.0f : playbackSpeed));
        }
        notifyListeners();
    }

    public boolean isSubtitlesEnabled() {
        return activeSubtitleUrl != null && !activeSubtitleUrl.isEmpty();
    }

    @Nullable
    public String getActiveSubtitleLabel() {
        return activeSubtitleLabel;
    }

    @Nullable
    public String getActiveSubtitleLangTag() {
        return activeSubtitleLangTag;
    }

    public boolean hasNext() {
        return !shortClipMode && (!queue.isEmpty()
                || (!queueOnly && currentVideo != null && !currentVideo.relatedVideos.isEmpty()));
    }

    public boolean hasPrevious() {
        return !shortClipMode && (!previousStack.isEmpty()
                || (player != null && player.getCurrentPosition() > 3500L));
    }

    public void skipToNext() {
        if (shortClipMode) return;
        if (!playNextInQueue() && !queueOnly
                && currentVideo != null && !currentVideo.relatedVideos.isEmpty()) {
            loadAndPlay(currentVideo.relatedVideos.get(0).url);
        }
    }

    public void skipToPrevious() {
        if (shortClipMode) return;
        if (player != null && player.getCurrentPosition() > 3500L) {
            player.seekTo(0L);
            return;
        }
        if (!previousStack.isEmpty()) {
            VideoItem prev = previousStack.pop();
            skipPushPreviousOnce = true;
            reloadVideoWithState(prev.url, 0L, true);
        }
    }

    @NonNull
    public List<VideoItem> getQueue() {
        return Collections.unmodifiableList(new ArrayList<>(queue));
    }

    private void persistQueue() {
        if (queueStore != null) {
            queueStore.saveAll(queue);
        }
    }

    public void enqueue(@NonNull VideoItem item) {
        if (!queue.contains(item)) {
            queue.add(item);
            persistQueue();
            notifyListeners();
        }
    }

    public void removeFromQueue(@NonNull VideoItem item) {
        if (queue.remove(item)) {
            persistQueue();
            notifyListeners();
        }
    }

    public void clearQueue() {
        queue.clear();
        persistQueue();
        notifyListeners();
    }

    public boolean moveQueueItem(int fromIndex, int toIndex) {
        if (fromIndex < 0 || fromIndex >= queue.size()
                || toIndex < 0 || toIndex >= queue.size()
                || fromIndex == toIndex) {
            return false;
        }
        VideoItem moved = queue.remove(fromIndex);
        queue.add(toIndex, moved);
        persistQueue();
        notifyListeners();
        return true;
    }

    public void playPlaylist(@NonNull List<VideoItem> items) {
        if (items.isEmpty()) return;
        queue.clear();
        for (int i = 1; i < items.size(); i++) {
            VideoItem item = items.get(i);
            if (!item.url.isEmpty() && !queue.contains(item)) {
                queue.add(item);
            }
        }
        persistQueue();
        playQueuedVideo(items.get(0).url);
    }

    public void playQueuedVideo(@NonNull String url) {
        loadAndPlayWithMode(url, 0L, true, null, null, null, true);
    }

    public boolean isShortClipMode() { return shortClipMode; }

    /** Change presentation without resetting playback, queue selection or the repeat preference. */
    public void setShortClipMode(boolean enabled) {
        if (shortClipMode == enabled) return;
        shortClipMode = enabled;
        if (!enabled) {
            clearShortBuffer();
        }
        if (player != null) {
            player.setRepeatMode((repeatOne || enabled) ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        }
    }

    public void playShortClip(@NonNull String url) {
        // Leave any saved queue unchanged and loop this single clip independently of the global preference.
        queueOnly = false;
        setShortClipMode(true);
        loadAndPlayWithStateInternal(url, 0L, true, false, null, null, false);
        if (loading && player != null) player.pause();
    }

    public void reloadVideoWithState(@NonNull String url, long position, boolean play) {
        if (shortClipMode) {
            loadAndPlayWithStateInternal(url, position, play, null, null, null, false);
        } else {
            loadAndPlayWithMode(url, position, play, null, null, null, queueOnly);
        }
    }

    public void loadAndPlay(@NonNull String url) {
        loadAndPlayWithState(url, 0L, true, null, null, null);
    }

    public void loadAndPlayWithState(
            @NonNull String url,
            long startPositionMs,
            boolean playWhenReady,
            @Nullable Boolean audioOnlyOverride,
            @Nullable Boolean repeatOneOverride,
            @Nullable Float speedOverride) {
        loadAndPlayWithMode(url, startPositionMs, playWhenReady, audioOnlyOverride, repeatOneOverride, speedOverride, false);
    }

    public void loadAndPlayWithMode(@NonNull String url, long position, boolean play,
            @Nullable Boolean audioOnlyOverride, @Nullable Boolean repeatOneOverride,
            @Nullable Float speedOverride, boolean onlyQueue) {
        queueOnly = onlyQueue;
        setShortClipMode(false);
        loadAndPlayWithStateInternal(url, position, play, audioOnlyOverride, repeatOneOverride, speedOverride, false);
    }

    private void loadAndPlayWithStateInternal(
            @NonNull String url, long startPositionMs, boolean playWhenReady,
            @Nullable Boolean audioOnlyOverride, @Nullable Boolean repeatOneOverride,
            @Nullable Float speedOverride, boolean retry) {
        if (!retry) retainForPlaybackOrReceiver();
        if (!retry) retriedAfterError = false;
        if (audioOnlyOverride != null) {
            audioOnly = audioOnlyOverride;
            applyTrackPreferences(!audioOnly, audioOnly);
        }
        if (repeatOneOverride != null) {
            repeatOne = repeatOneOverride;
            if (player != null) {
                player.setRepeatMode((repeatOne || shortClipMode) ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
            }
        }
        if (speedOverride != null) {
            float clampedSpeed = Math.max(0.5f, Math.min(2.0f, speedOverride));
            playbackSpeed = clampedSpeed;
            if (!tempFastForward && player != null) {
                player.setPlaybackParameters(new PlaybackParameters(clampedSpeed));
            }
        }

        final long clampedPos = Math.max(0L, startPositionMs);
        final int requestId = ++loadSerial;
        requestStarted = android.os.SystemClock.elapsedRealtime();
        frameRequest = -1;
        pendingUrl = url;
        loading = true;
        errorMessage = null;
        notifyListeners();

        Log.i(TAG, "Extracting stream info: " + url + " (startMs=" + clampedPos + ")");
        YouTubeRepository.Callback<ExtractedVideo> callback = new YouTubeRepository.Callback<>() {
            @Override
            public void onSuccess(@NonNull ExtractedVideo result) {
                if (requestId != loadSerial || player == null) return;
                lookupReady = android.os.SystemClock.elapsedRealtime();
                frameRequest = requestId;
                loading = false;
                pendingUrl = null;
                // Preserve changes to Play/Pause made while a failed source was being refreshed.
                boolean start = retry ? player.getPlayWhenReady() : playWhenReady;
                playExtractedVideo(result, clampedPos, start && requestId != backgroundPausedLoadSerial);
            }

            @Override
            public void onError(@NonNull Throwable error) {
                if (requestId != loadSerial || player == null) return;
                loading = false;
                errorMessage = error.getMessage() != null
                        ? error.getMessage()
                        : "Failed to load YouTube video.";
                Log.e(TAG, "Extraction failed for " + url, error);
                notifyListeners();
            }
        };
        PreparedShort prepared = shortClipMode && !retry ? preparedShorts.remove(url) : null;
        if (prepared != null && android.os.SystemClock.elapsedRealtime()
                - prepared.preparedAt < SHORT_PREPARATION_TTL_MS) {
            shortBeingOpened = prepared;
            try {
                callback.onSuccess(prepared.video);
            } finally {
                discardBufferedShort(prepared);
                shortBeingOpened = null;
            }
        } else if (shortClipMode && !retry && url.equals(preparingShortUrl)) {
            discardBufferedShort(prepared);
            preparingShortWaiter = callback;
        } else {
            discardBufferedShort(prepared);
            YouTubeRepository.loadVideo(url, !shortClipMode && !retry, callback);
        }
    }

    public boolean isPlayingOffline() { return offlineEntry != null; }

    public boolean isPlayingOffline(@NonNull OfflineStore.Entry entry) {
        return offlineEntry != null && offlineEntry.file.equals(entry.file);
    }

    public void playOffline(@NonNull OfflineStore.Entry entry) {
        if (player == null || !entry.file.isFile()) return;
        retainForPlaybackOrReceiver();
        ++loadSerial;
        pendingUrl = null;
        loading = false;
        errorMessage = null;
        offlineEntry = entry;
        queueOnly = false;
        setShortClipMode(false);
        currentVideoFromShorts = false;
        Uri media = Uri.fromFile(entry.file);
        String mediaUrl = media.toString();
        audioOnly = entry.audioOnly;
        currentQualityIndex = 0;
        currentAudioTrackIndex = 0;
        activeSubtitleUrl = null;
        activeSubtitleLabel = null;
        activeSubtitleLangTag = null;
        List<ExtractedVideo.QualityOption> qualities = entry.audioOnly ? List.of() : List.of(
                new ExtractedVideo.QualityOption(entry.quality, "saved", mediaUrl, null, null, false, 0, 0));
        currentVideo = new ExtractedVideo(entry.item, null, null, -1L, -1L, -1L, qualities,
                null, null, null, null, List.of(), List.of(), List.of());

        applyTrackPreferences(!audioOnly, audioOnly);
        androidx.media3.datasource.DefaultDataSource.Factory files =
                new androidx.media3.datasource.DefaultDataSource.Factory(this);
        MediaItem local = buildMediaItem(entry.item, audioOnly).buildUpon()
                .setUri(media)
                .build();
        player.setMediaSource(new ProgressiveMediaSource.Factory(files).createMediaSource(local));
        clearAdoptedShortSource();
        player.setRepeatMode((repeatOne || shortClipMode) ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        player.setPlaybackParameters(new PlaybackParameters(playbackSpeed));
        player.prepare();
        player.setPlayWhenReady(true);
        if (isFloatingMiniPlayerActive()) {
            floatingOverlay.setAudioOnlyMode(audioOnly, entry.item.title);
            floatingOverlay.attachPlayer(player);
        }
        notifyListeners();
    }

    public void playExtractedVideo(@NonNull ExtractedVideo video) {
        playExtractedVideo(video, 0L, true);
    }

    public void playExtractedVideo(
            @NonNull ExtractedVideo video,
            long startPositionMs,
            boolean playWhenReady) {
        if (player == null) return;
        if (skipPushPreviousOnce) {
            skipPushPreviousOnce = false;
        } else if (!shortClipMode && !currentVideoFromShorts && currentVideo != null
                && !currentVideo.item.url.equals(video.item.url)) {
            previousStack.push(currentVideo.item);
            while (previousStack.size() > 30) {
                previousStack.removeLast();
            }
        }
        offlineEntry = null;
        currentVideo = video;
        currentVideoFromShorts = shortClipMode;
        currentQualityIndex = resolveInitialQualityIndex(video);
        if (currentQualityIndex >= 0 && currentQualityIndex < video.videoQualities.size()) {
            Log.i(TAG, "Phone quality selected=" + video.videoQualities.get(currentQualityIndex).label);
        }
        currentAudioTrackIndex = 0;
        errorMessage = null;
        if (!shortClipMode && queue.remove(video.item)) {
            persistQueue();
        }
        activeSubtitleUrl = null;
        activeSubtitleLabel = null;
        activeSubtitleLangTag = null;

        if (getApplication() instanceof TubePocketApp app) {
            app.getHistoryStore().record(video.item);
        }

        ExtractedVideo.AudioTrackOption activeAudio = getActiveAudioTrack();
        Log.i(TAG, "Loaded video: " + video.item.title
                + " | uploaded=" + video.uploadDateTimeText
                + " | likes=" + video.getLikeCount()
                + " | qualities=" + video.videoQualities.size()
                + " | audioTracks=" + video.audioTracks.size()
                + " | audioTrack=" + (activeAudio != null ? activeAudio.label : "default")
                + " | subtitles=" + video.subtitles.size()
                + " | audioOnlyAvailable=" + (video.bestAudioUrl != null));

        prepareCurrentSource(Math.max(0L, startPositionMs), playWhenReady);
        if (isFloatingMiniPlayerActive()) {
            floatingOverlay.setAudioOnlyMode(audioOnly, video.item.title);
            floatingOverlay.attachPlayer(player);
        }
        notifyListeners();

        if (video.getDislikeCount() < 0 && video.videoId != null && !video.videoId.isEmpty()) {
            YouTubeRepository.fetchVotes(video.videoId, new YouTubeRepository.Callback<long[]>() {
                @Override
                public void onSuccess(@NonNull long[] votes) {
                    video.applyVotes(votes[0], votes[1]);
                    Log.i(TAG, "Votes loaded for " + video.videoId
                            + ": likes=" + video.getLikeCount()
                            + ", dislikes=" + video.getDislikeCount());
                    if (currentVideo == video) {
                        notifyListeners();
                    }
                }

                @Override
                public void onError(@NonNull Throwable error) {
                    video.applyVotes(-1L, -1L);
                    if (currentVideo == video) {
                        notifyListeners();
                    }
                }
            });
        }
    }

    public void setSubtitleTrack(
            @Nullable String vttUrl,
            @Nullable String label,
            @Nullable String langTag,
            boolean persistEnabled,
            @Nullable String persistLangCode) {
        activeSubtitleUrl = vttUrl;
        activeSubtitleLabel = label;
        activeSubtitleLangTag = langTag;

        SharedPreferences.Editor editor = getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
                .remove(KEY_CC_ENABLED);
        if (persistLangCode != null && !persistLangCode.isEmpty()) {
            editor.putString(KEY_CC_LANG, persistLangCode);
        }
        editor.apply();

        applyTrackPreferences(!audioOnly, audioOnly);
        if (currentVideo != null && !audioOnly && player != null) {
            long pos = Math.max(0L, player.getCurrentPosition());
            boolean playWhenReady = player.getPlayWhenReady();
            prepareCurrentSource(pos, playWhenReady);
        }
        notifyListeners();
    }

    public void setAudioTrackIndex(int index) {
        if (currentVideo == null || index < 0 || index >= currentVideo.audioTracks.size()) return;
        if (index == currentAudioTrackIndex) return;
        currentAudioTrackIndex = index;
        if (player != null) {
            long pos = Math.max(0L, player.getCurrentPosition());
            boolean playWhenReady = player.getPlayWhenReady();
            prepareCurrentSource(pos, playWhenReady);
        }
        notifyListeners();
    }

    public void setQualityIndex(int index) {
        if (offlineEntry != null) return;
        if (currentVideo == null || index < 0 || index >= currentVideo.videoQualities.size()) return;
        savePreferredQuality(currentVideo.videoQualities.get(index));
        if (index == currentQualityIndex && !audioOnly) return;
        long pos = Math.max(0L, player.getCurrentPosition());
        boolean playWhenReady = player.getPlayWhenReady();
        currentQualityIndex = index;
        audioOnly = false;
        applyTrackPreferences(true, false);
        prepareCurrentSource(pos, playWhenReady);
        notifyListeners();
    }

    private int resolveInitialQualityIndex(@NonNull ExtractedVideo video) {
        SharedPreferences prefs = getSharedPreferences(PREFS_UI, MODE_PRIVATE);
        int savedHeight = prefs.getInt(KEY_PREF_QUALITY_HEIGHT, 0);
        boolean preferHighFps = prefs.getBoolean(KEY_PREF_QUALITY_HIGH_FPS, false);
        return video.preferredQualityIndex(savedHeight, preferHighFps);
    }

    private void savePreferredQuality(@NonNull ExtractedVideo.QualityOption opt) {
        if (opt.isHls || opt.height <= 0) return;
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
                .putInt(KEY_PREF_QUALITY_HEIGHT, opt.height)
                .putBoolean(KEY_PREF_QUALITY_HIGH_FPS, opt.isHighFps())
                .putString(KEY_PREF_QUALITY_LABEL, opt.label)
                .apply();
    }

    @Nullable
    public String getPreferredQualityLabel() {
        SharedPreferences prefs = getSharedPreferences(PREFS_UI, MODE_PRIVATE);
        if (prefs.getInt(KEY_PREF_QUALITY_HEIGHT, 0) <= 0) return null;
        String label = prefs.getString(KEY_PREF_QUALITY_LABEL, "");
        return label.isEmpty() ? null : label;
    }

    public void resetPreferredQuality() {
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
                .remove(KEY_PREF_QUALITY_HEIGHT)
                .remove(KEY_PREF_QUALITY_HIGH_FPS)
                .remove(KEY_PREF_QUALITY_LABEL)
                .apply();
        if (currentVideo != null && !audioOnly && player != null) {
            int defaultIdx = currentVideo.defaultQualityIndex();
            if (defaultIdx != currentQualityIndex) {
                long pos = Math.max(0L, player.getCurrentPosition());
                boolean playWhenReady = player.getPlayWhenReady();
                currentQualityIndex = defaultIdx;
                prepareCurrentSource(pos, playWhenReady);
            }
        }
        notifyListeners();
    }

    public void setAudioOnlyMode(boolean enabled) {
        if (audioOnly == enabled) return;
        if (offlineEntry != null) {
            if (!enabled && offlineEntry.audioOnly) return;
            audioOnly = enabled;
            applyTrackPreferences(!enabled, enabled);
            notifyListeners();
            return;
        }
        audioOnly = enabled;

        if (currentVideo == null) {
            applyTrackPreferences(!enabled, enabled);
            if (isFloatingMiniPlayerActive()) {
                floatingOverlay.setAudioOnlyMode(enabled, null);
            }
            notifyListeners();
            return;
        }

        long pos = Math.max(0L, player.getCurrentPosition());
        boolean playWhenReady = player.getPlayWhenReady();
        if (enabled) {
            if (currentVideo.bestAudioUrl != null) {
                applyTrackPreferences(true, true);
                prepareAudioOnlySource(pos, playWhenReady);
            } else {
                applyTrackPreferences(false, true);
                updateCurrentItemMetadata();
            }
        } else {
            applyTrackPreferences(true, false);
            prepareCurrentSource(pos, playWhenReady);
        }
        if (isFloatingMiniPlayerActive()) {
            floatingOverlay.setAudioOnlyMode(enabled, currentVideo.item.title);
            floatingOverlay.attachPlayer(player);
        }
        if (enabled && mediaSession != null && player != null && player.getPlayWhenReady()) {
            onUpdateNotification(mediaSession, true);
        }
        notifyListeners();
    }

    public void setPlaybackSpeed(float speed) {
        playbackSpeed = speed;
        if (!tempFastForward && player != null) {
            player.setPlaybackParameters(new PlaybackParameters(speed));
        }
        notifyListeners();
    }

    public boolean enterFloatingMiniPlayer() {
        if (currentVideo == null || !Settings.canDrawOverlays(this)) return false;
        floatingOverlay.show(player, audioOnly, currentVideo.item.title);
        notifyListeners();
        return true;
    }

    public void exitFloatingMiniPlayer(boolean reopenMainActivity) {
        if (floatingOverlay != null && floatingOverlay.isShowing()) {
            floatingOverlay.hide();
        }
        if (reopenMainActivity) {
            Intent intent = new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(intent);
        }
        notifyListeners();
    }

    public void pauseAndStopIfIdle() {
        if (isCarReceiverActive()) return;
        if (player != null) {
            player.pause();
        }
        if (!isFloatingMiniPlayerActive() && !audioOnly) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopStartedService();
        }
        notifyListeners();
    }

    public void stopLocalPlayback() {
        queueOnly = false;
        setShortClipMode(false);
        currentVideoFromShorts = false;
        ++loadSerial;
        loading = false;
        pendingUrl = null;
        errorMessage = null;
        currentVideo = null;
        offlineEntry = null;
        audioOnly = false;
        exitFloatingMiniPlayer(false);
        if (player != null) {
            player.stop();
            player.clearMediaItems();
        }
        clearAdoptedShortSource();
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (!isCarReceiverActive()) stopStartedService();
        notifyListeners();
    }

    private boolean playNextInQueue() {
        if (queue.isEmpty()) return false;
        VideoItem next = queue.remove(0);
        persistQueue();
        playQueuedVideo(next.url);
        return true;
    }

    private void prepareCurrentSource(long startPositionMs, boolean playWhenReady) {
        if (currentVideo == null || player == null) return;
        if (audioOnly && currentVideo.bestAudioUrl != null) {
            prepareAudioOnlySource(startPositionMs, playWhenReady);
            return;
        }
        if (currentVideo.videoQualities.isEmpty()) {
            if (currentVideo.bestAudioUrl != null) {
                audioOnly = true;
                prepareAudioOnlySource(startPositionMs, playWhenReady);
                return;
            }
            errorMessage = "No playable video or audio streams found.";
            notifyListeners();
            return;
        }

        int safeIdx = Math.min(currentQualityIndex, currentVideo.videoQualities.size() - 1);
        MediaSource subtitleSource = createActiveSubtitleSource();
        MediaSource prefetched = null;
        MediaSource previouslyAdopted = adoptedShortSource;
        var prepared = shortBeingOpened;
        if (shortClipMode && startPositionMs == 0L && subtitleSource == null && shortsPreloader != null
                && prepared != null && prepared.video == currentVideo && prepared.source != null
                && prepared.qualityIndex == safeIdx && currentAudioTrackIndex == 0) {
            prefetched = shortsPreloader.getMediaSource(prepared.source.getMediaItem());
        }
        MediaSource source = prefetched != null ? prefetched
                : buildVideoSource(currentVideo, safeIdx, getActiveAudioTrack(), subtitleSource);
        if (prefetched != null) {
            Log.d("TPShorts", "Handing off prepared Shorts source to player");
            adoptedShortSource = prepared.source;
            prepared.source = null;
        } else {
            adoptedShortSource = null;
        }

        player.setMediaSource(source, startPositionMs);
        if (previouslyAdopted != null && shortsPreloader != null) {
            shortsPreloader.remove(previouslyAdopted.getMediaItem());
        }
        player.setRepeatMode((repeatOne || shortClipMode) ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        player.setPlaybackParameters(new PlaybackParameters(tempFastForward ? 2.0f : playbackSpeed));
        player.prepare();
        player.setPlayWhenReady(playWhenReady);
    }

    @NonNull
    private MediaSource buildVideoSource(@NonNull ExtractedVideo video, int safeIdx,
            @Nullable ExtractedVideo.AudioTrackOption activeAudio, @Nullable MediaSource subtitleSource) {
        ExtractedVideo.QualityOption quality = video.videoQualities.get(safeIdx);
        String activeAudioUrl = activeAudio != null ? activeAudio.audioUrl : quality.audioUrl;
        String activeAudioCodec = activeAudio != null ? activeAudio.codec : video.bestAudioCodec;
        ItagItem activeAudioItag = activeAudio != null ? activeAudio.itagItem : video.bestAudioItagItem;
        String activeAudioLabel = activeAudio != null ? activeAudio.label : "default";
        Log.i(TAG, "Playing " + quality.label + " (" + quality.codec + ") | audio="
                + activeAudioCodec + " | audioTrack=" + activeAudioLabel);
        MediaItem mediaItem = buildMediaItem(video.item, false);

        MediaSource source;
        if (quality.isHls) {
            Log.i(TAG, "Source mode: HLS");
            MediaSource hls = new HlsMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem.buildUpon()
                    .setUri(Uri.parse(quality.videoUrl)).build());
            source = subtitleSource != null ? new MergingMediaSource(true, hls, subtitleSource) : hls;
        } else if (quality.audioUrl != null && activeAudioUrl != null) {
            long durationSec = video.item.durationSeconds;
            MediaItem videoItem = mediaItem.buildUpon().setUri(Uri.parse(quality.videoUrl)).build();
            MediaItem audioItem = MediaItem.fromUri(activeAudioUrl);
            MediaSource videoSource = createAdaptiveSource(
                    quality.videoUrl, quality.itagItem, durationSec, videoItem, "video");
            MediaSource audioSource = createAdaptiveSource(
                    activeAudioUrl, activeAudioItag, durationSec, audioItem, "audio");
            source = subtitleSource != null
                    ? new MergingMediaSource(true, videoSource, audioSource, subtitleSource)
                    : new MergingMediaSource(true, videoSource, audioSource);
        } else {
            Log.i(TAG, "Source mode: PROGRESSIVE (muxed)");
            MediaSource prog = new ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(mediaItem.buildUpon().setUri(Uri.parse(quality.videoUrl)).build());
            source = subtitleSource != null ? new MergingMediaSource(true, prog, subtitleSource) : prog;
        }

        return source;
    }

    @Nullable
    private MediaSource createActiveSubtitleSource() {
        if (audioOnly || activeSubtitleUrl == null || activeSubtitleUrl.isEmpty()) {
            return null;
        }
        try {
            Format textFormat = new Format.Builder()
                    .setSampleMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage(activeSubtitleLangTag != null ? activeSubtitleLangTag : "und")
                    .setLabel(activeSubtitleLabel != null ? activeSubtitleLabel : "Captions")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT | C.SELECTION_FLAG_FORCED)
                    .build();
            DefaultSubtitleParserFactory parserFactory = new DefaultSubtitleParserFactory();
            ExtractorsFactory subtitleExtractorsFactory = () -> new Extractor[]{
                    new SubtitleExtractor(parserFactory.create(textFormat), textFormat)
            };
            return new ProgressiveMediaSource.Factory(subtitleDataSourceFactory, subtitleExtractorsFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(activeSubtitleUrl)));
        } catch (Throwable error) {
            Log.w(TAG, "Unable to create subtitle source", error);
            return null;
        }
    }

    private void prepareAudioOnlySource(long startPositionMs, boolean playWhenReady) {
        if (currentVideo == null || player == null) return;
        ExtractedVideo.AudioTrackOption activeAudio = getActiveAudioTrack();
        String audioUrl = activeAudio != null ? activeAudio.audioUrl : currentVideo.bestAudioUrl;
        if (audioUrl == null) return;
        String audioCodec = activeAudio != null ? activeAudio.codec : currentVideo.bestAudioCodec;
        ItagItem audioItag = activeAudio != null ? activeAudio.itagItem : currentVideo.bestAudioItagItem;
        String audioLabel = activeAudio != null ? activeAudio.label : "default";
        Log.i(TAG, "Playing Audio Only | audio=" + audioCodec + " | audioTrack=" + audioLabel);
        MediaItem mediaItem = buildMediaItem(currentVideo.item, true)
                .buildUpon()
                .setUri(Uri.parse(audioUrl))
                .build();
        MediaSource audioSource = createAdaptiveSource(
                audioUrl,
                audioItag,
                currentVideo.item.durationSeconds,
                mediaItem,
                "audioOnly");
        player.setMediaSource(audioSource, startPositionMs);
        clearAdoptedShortSource();
        player.setRepeatMode((repeatOne || shortClipMode) ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        player.setPlaybackParameters(new PlaybackParameters(tempFastForward ? 2.0f : playbackSpeed));
        player.prepare();
        player.setPlayWhenReady(playWhenReady);
    }

    @NonNull
    private MediaSource createAdaptiveSource(
            @NonNull String url,
            @Nullable ItagItem itagItem,
            long durationSeconds,
            @NonNull MediaItem mediaItem,
            @NonNull String roleTag) {
        if (itagItem != null
                && itagItem.getInitStart() >= 0 && itagItem.getInitEnd() > itagItem.getInitStart()
                && itagItem.getIndexStart() >= 0 && itagItem.getIndexEnd() > itagItem.getIndexStart()) {
            try {
                String mpd = YoutubeProgressiveDashManifestCreator.fromProgressiveStreamingUrl(
                        url, itagItem, durationSeconds);
                DashManifest manifest = new DashManifestParser().parse(
                        Uri.parse(url),
                        new ByteArrayInputStream(mpd.getBytes(StandardCharsets.UTF_8)));
                Log.i(TAG, "Source mode (" + roleTag + "): DASH");
                return new DashMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(manifest, mediaItem);
            } catch (Throwable error) {
                Log.w(TAG, "DASH manifest failed for " + roleTag + ", falling back to PROGRESSIVE", error);
            }
        }
        Log.i(TAG, "Source mode (" + roleTag + "): PROGRESSIVE");
        return new ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem);
    }

    private void applyTrackPreferences(boolean videoEnabled, boolean audioOffload) {
        TrackSelectionParameters.AudioOffloadPreferences offloadPrefs =
                new TrackSelectionParameters.AudioOffloadPreferences.Builder()
                        .setAudioOffloadMode(audioOffload
                                ? TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                                : TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED)
                        .build();
        TrackSelectionParameters params = player.getTrackSelectionParameters()
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !videoEnabled)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !isSubtitlesEnabled() || audioOffload)
                .setAudioOffloadPreferences(offloadPrefs)
                .build();
        player.setTrackSelectionParameters(params);
    }

    private void updateCurrentItemMetadata() {
        if (currentVideo == null) return;
        MediaItem current = player.getCurrentMediaItem();
        if (current == null) return;
        MediaItem updated = current.buildUpon()
                .setMediaMetadata(buildMediaMetadata(currentVideo.item, audioOnly))
                .build();
        player.replaceMediaItem(player.getCurrentMediaItemIndex(), updated);
    }

    @NonNull
    private MediaItem buildMediaItem(@NonNull VideoItem item, boolean isAudioOnly) {
        return new MediaItem.Builder()
                .setMediaId(item.url)
                .setMediaMetadata(buildMediaMetadata(item, isAudioOnly))
                .build();
    }

    @NonNull
    private MediaMetadata buildMediaMetadata(@NonNull VideoItem item, boolean isAudioOnly) {
        String artist = isAudioOnly ? item.uploader + " • Audio Only" : item.uploader;
        MediaMetadata.Builder builder = new MediaMetadata.Builder()
                .setTitle(item.title)
                .setArtist(artist)
                .setSubtitle(artist);
        if (item.thumbnailUrl != null && !item.thumbnailUrl.isEmpty()) {
            builder.setArtworkUri(Uri.parse(item.thumbnailUrl));
        }
        return builder.build();
    }

    @Override
    public void onTaskRemoved(@Nullable Intent rootIntent) {
        if (isCarReceiverActive()) return;
        if (player != null && !player.getPlayWhenReady() && !isFloatingMiniPlayerActive()) {
            stopSelf();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        if (bufferNetwork != null) {
            bufferNetwork.close();
            bufferNetwork = null;
        }
        if (shortsPreloader != null) {
            shortsPreloader.release();
            shortsPreloader = null;
        }
        playbackDiagnosticHandler.removeCallbacks(noteBufferingWait);
        if (currentVideo != null) PlaybackDiagnostics.record(this, "Playback service closed");
        stopCarReceiver();
        activeInstance = null;
        if (floatingOverlay != null) {
            floatingOverlay.hide();
        }
        if (mediaSession != null) {
            mediaSession.release();
            mediaSession = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        listeners.clear();
        super.onDestroy();
    }
}
