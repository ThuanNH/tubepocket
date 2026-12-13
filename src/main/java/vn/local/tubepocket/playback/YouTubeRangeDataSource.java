package vn.local.tubepocket.playback;

import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

@OptIn(markerClass = UnstableApi.class)
public final class YouTubeRangeDataSource implements DataSource {
    public static final class Factory implements DataSource.Factory {
        private final DataSource.Factory upstreamFactory;
        private final AtomicLong requestNumber = new AtomicLong(0L);

        public Factory(@NonNull DataSource.Factory upstreamFactory) {
            this.upstreamFactory = upstreamFactory;
        }

        @NonNull
        @Override
        public DataSource createDataSource() {
            return new YouTubeRangeDataSource(upstreamFactory.createDataSource(), requestNumber);
        }
    }

    private final DataSource upstream;
    private final AtomicLong requestNumber;

    private YouTubeRangeDataSource(
            @NonNull DataSource upstream,
            @NonNull AtomicLong requestNumber) {
        this.upstream = upstream;
        this.requestNumber = requestNumber;
    }

    @Override
    public void addTransferListener(@NonNull TransferListener transferListener) {
        upstream.addTransferListener(transferListener);
    }

    @Override
    public long open(@NonNull DataSpec dataSpec) throws IOException {
        Uri uri = dataSpec.uri;
        String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
        String path = uri.getPath() != null ? uri.getPath() : "";

        boolean isGoogleVideoPlayback =
                (host.equals("googlevideo.com") || host.endsWith(".googlevideo.com"))
                        && path.contains("videoplayback");

        if (!isGoogleVideoPlayback) {
            return upstream.open(dataSpec);
        }

        long seq = requestNumber.incrementAndGet();
        if (dataSpec.length != C.LENGTH_UNSET && dataSpec.length > 0) {
            long end = dataSpec.position + dataSpec.length - 1;
            Uri rewritten = rewriteQuery(uri, dataSpec.position + "-" + end, String.valueOf(seq));
            DataSpec rangeSpec = dataSpec.buildUpon()
                    .setUri(rewritten)
                    .setPosition(0L)
                    .setLength(C.LENGTH_UNSET)
                    .build();
            return upstream.open(rangeSpec);
        }

        Uri rewritten = rewriteQuery(uri, null, String.valueOf(seq));
        DataSpec seqSpec = dataSpec.buildUpon().setUri(rewritten).build();
        return upstream.open(seqSpec);
    }

    @Override
    public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
        return upstream.read(buffer, offset, length);
    }

    @Nullable
    @Override
    public Uri getUri() {
        return upstream.getUri();
    }

    @NonNull
    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return upstream.getResponseHeaders();
    }

    @Override
    public void close() throws IOException {
        upstream.close();
    }

    @NonNull
    private static Uri rewriteQuery(
            @NonNull Uri uri,
            @Nullable String rangeValue,
            @NonNull String rnValue) {
        Uri.Builder builder = uri.buildUpon().clearQuery();
        for (String name : uri.getQueryParameterNames()) {
            if ("range".equals(name) || "rn".equals(name)) continue;
            for (String value : uri.getQueryParameters(name)) {
                builder.appendQueryParameter(name, value);
            }
        }
        if (rangeValue != null) {
            builder.appendQueryParameter("range", rangeValue);
        }
        builder.appendQueryParameter("rn", rnValue);
        return builder.build();
    }
}
