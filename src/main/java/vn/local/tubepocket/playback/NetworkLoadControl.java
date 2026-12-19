package vn.local.tubepocket.playback;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.TrackGroupArray;
import androidx.media3.exoplayer.trackselection.ExoTrackSelection;
import androidx.media3.exoplayer.upstream.Allocator;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Keep Media3's native lifecycle, thresholds and allocator; constrain only HTTP(S) forward loading. */
final class NetworkLoadControl implements LoadControl {
    private final DefaultLoadControl delegate = new DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 1_000, 2_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build();
    private final BooleanSupplier limitedNetwork;
    private final Timeline.Period period = new Timeline.Period();
    private final Timeline.Window window = new Timeline.Window();
    // Accessed on the shared Media3 playback/preload thread, as for DefaultLoadControl.
    private final Map<PlayerId, MeteredForwardBuffer> active = new HashMap<>();

    NetworkLoadControl(BooleanSupplier limitedNetwork) {
        this.limitedNetwork = limitedNetwork;
    }

    @Override public void onPrepared(PlayerId playerId) {
        active.remove(playerId);
        delegate.onPrepared(playerId);
    }

    @Override public void onTracksSelected(Parameters params, TrackGroupArray groups,
            ExoTrackSelection[] selections) {
        delegate.onTracksSelected(params, groups, selections);
    }

    @Override public void onStopped(PlayerId playerId) {
        active.remove(playerId);
        delegate.onStopped(playerId);
    }

    @Override public void onReleased(PlayerId playerId) {
        active.remove(playerId);
        delegate.onReleased(playerId);
    }

    @Override public Allocator getAllocator(PlayerId playerId) { return delegate.getAllocator(playerId); }

    @Override public long getBackBufferDurationUs(PlayerId playerId) {
        return delegate.getBackBufferDurationUs(playerId);
    }

    @Override public boolean retainBackBufferFromKeyframe(PlayerId playerId) {
        return delegate.retainBackBufferFromKeyframe(playerId);
    }

    @Override public boolean shouldStartPlayback(Parameters params) {
        return delegate.shouldStartPlayback(params);
    }

    @Override public boolean shouldContinueLoading(Parameters params) {
        boolean normal = delegate.shouldContinueLoading(params);
        boolean limited = limitedNetwork.getAsBoolean();
        if (PlayerId.PRELOAD.equals(params.playerId)) return normal && !limited;
        boolean remote = limited && isHttpStream(params);
        return active.computeIfAbsent(params.playerId, ignored -> new MeteredForwardBuffer())
                .shouldLoad(limited, remote, normal, params.bufferedDurationUs, params.playbackSpeed);
    }

    @Override public boolean shouldContinuePreloading(PlayerId playerId, Timeline timeline,
            MediaSource.MediaPeriodId mediaPeriodId, long bufferedDurationUs) {
        return (!PlayerId.PRELOAD.equals(playerId) || !limitedNetwork.getAsBoolean())
                && delegate.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs);
    }

    private boolean isHttpStream(Parameters params) {
        int index = params.timeline.getIndexOfPeriod(params.mediaPeriodId.periodUid);
        if (index == androidx.media3.common.C.INDEX_UNSET) return false;
        int windowIndex = params.timeline.getPeriod(index, period).windowIndex;
        MediaItem.LocalConfiguration config = params.timeline.getWindow(windowIndex, window).mediaItem.localConfiguration;
        if (config == null) return false;
        String scheme = config.uri.getScheme();
        return "https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme);
    }
}
