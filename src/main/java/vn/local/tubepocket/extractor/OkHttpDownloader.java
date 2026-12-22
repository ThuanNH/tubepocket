package vn.local.tubepocket.extractor;

import androidx.annotation.NonNull;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.stream.StreamExtractor;
import com.grack.nanojson.JsonWriter;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.ResponseBody;

public final class OkHttpDownloader extends Downloader {
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static volatile OkHttpDownloader instance;
    private final OkHttpClient client;
    private static final ThreadLocal<LookupCancellation> CURRENT_LOOKUP = new ThreadLocal<>();
    private static final java.util.concurrent.atomic.AtomicInteger ACTIVE_TIMED_PAGE_FETCHES =
            new java.util.concurrent.atomic.AtomicInteger();
    private static final ThreadLocal<Boolean> PAGE_FETCH_WORKER = new ThreadLocal<>();

    static void beginPageFetchTiming() {
        PAGE_FETCH_WORKER.set(true);
        ACTIVE_TIMED_PAGE_FETCHES.incrementAndGet();
    }

    // One speculative read per foreground extraction. No shared response cache.
    private static final ExecutorService RELATED_IO =
            Executors.newSingleThreadExecutor(r -> new Thread(r, "phone-related"));
    private static final ThreadLocal<RelatedRead> RELATED = new ThreadLocal<>();

    private static final class RelatedRead {
        private final LookupCancellation cancellation = new LookupCancellation();
        private final Request original;
        private final Future<Response> response;

        RelatedRead(Request request) {
            original = request;
            response = RELATED_IO.submit(() -> {
                beginCancellableLookup(cancellation);
                try {
                    return getInstance().execute(request);
                } finally {
                    endCancellableLookup();
                }
            });
        }

        boolean matches(Request actual) {
            return original.url().equals(actual.url())
                    && original.httpMethod().equals(actual.httpMethod())
                    && original.headers().equals(actual.headers())
                    && Arrays.equals(original.dataToSend(), actual.dataToSend());
        }

        Response take() throws IOException, ReCaptchaException {
            long start = android.os.SystemClock.elapsedRealtime();
            try {
                Response result = response.get();
                android.util.Log.i("TubePocket", "Phone related wait ms="
                        + (android.os.SystemClock.elapsedRealtime() - start));
                return result;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted waiting for related videos", e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof ReCaptchaException challenge) throw challenge;
                if (cause instanceof IOException io) throw io;
                throw new IOException("Related videos unavailable", cause);
            }
        }
    }

    // The first player request in NewPipe 0.27 does not need the web client
    // version. Prepare that version and the related read alongside it. Join
    // before returning the first player response so the web phase sees one
    // initialized version, even when the first connection is slow.
    private static final ThreadLocal<java.util.concurrent.CompletableFuture<RelatedRead>> PREPARING =
            new ThreadLocal<>();

    static void startRelated(StreamExtractor source) {
        try {
            var locale = source.getExtractorLocalization();
            var country = source.getExtractorContentCountry();
            String videoId = source.getId();
            PREPARING.set(java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> prepareRelated(locale, country, videoId), RELATED_IO));
        } catch (Exception unavailable) {
            android.util.Log.i("TubePocket", "Phone related lookup using sequential path");
        }
    }

    private static RelatedRead prepareRelated(org.schabi.newpipe.extractor.localization.Localization locale,
            org.schabi.newpipe.extractor.localization.ContentCountry country, String videoId) {
        try {
            // Same read as NewPipe 0.27 onFetchPage. A changed request falls through
            // to normal networking and NewPipe still validates and parses the result.
            var body = YoutubeParsingHelper.prepareDesktopJsonBuilder(locale, country)
                    .value("videoId", videoId).value("contentCheckOk", true)
                    .value("racyCheckOk", true).done();
            Request request = Request.newBuilder()
                    .post(YoutubeParsingHelper.YOUTUBEI_V1_URL + "next?prettyPrint=false",
                            JsonWriter.string(body).getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    .headers(YoutubeParsingHelper.getYouTubeHeaders())
                    .setHeader("Content-Type", "application/json")
                    .localization(locale)
                    .build();
            return new RelatedRead(request);
        } catch (Exception unavailable) {
            android.util.Log.i("TubePocket", "Phone related lookup using sequential path");
            return null;
        }
    }

    private static void cancelRelated(RelatedRead pending) {
        if (pending != null && !pending.response.isDone()) {
            pending.cancellation.cancel();
            pending.response.cancel(true);
        }
    }

    static void endPageFetchTiming() {
        var preparation = PREPARING.get();
        PREPARING.remove();
        if (preparation != null) preparation.thenAccept(OkHttpDownloader::cancelRelated);
        cancelRelated(RELATED.get());
        RELATED.remove();
        PAGE_FETCH_WORKER.remove();
        ACTIVE_TIMED_PAGE_FETCHES.decrementAndGet();
    }

    private static String requestKind(okhttp3.HttpUrl url) {
        String path = url.encodedPath();
        if (path.equals("/sw.js_data")) return "bootstrap";
        if (path.endsWith("/player")) return "player";
        if (path.endsWith("/next")) return "related";
        if (path.equals("/watch")) return "watch-page";
        if (path.endsWith(".js")) return "static-script";
        if (path.endsWith("/search") || path.endsWith("/browse")) return "browse";
        return "other";
    }

    static final class LookupCancellation {
        private volatile boolean cancelled;
        private okhttp3.Call activeCall;

        boolean isCancelled() { return cancelled; }

        synchronized void attach(okhttp3.Call call) throws IOException {
            if (cancelled) throw new IOException("Lookup cancelled");
            activeCall = call;
        }

        synchronized void finish(okhttp3.Call call) {
            if (activeCall == call) activeCall = null;
        }

        synchronized void cancel() {
            cancelled = true;
            if (activeCall != null) activeCall.cancel();
        }
    }

    static void beginCancellableLookup(LookupCancellation cancellation) {
        CURRENT_LOOKUP.set(cancellation);
    }

    static void endCancellableLookup() {
        CURRENT_LOOKUP.remove();
    }

    // Keep diagnostics scoped to public bootstrap metadata. Never log hosts,
    // addresses, headers or body content. A call can try several connections.
    private static final class BootstrapTrace extends okhttp3.EventListener {
        private long start, dnsAt, connectAt, tlsAt, sentAt, headersAt;
        private long dns, tcp, tls, wait;
        private int attempts, failed;
        private long now() { return android.os.SystemClock.elapsedRealtime(); }
        @Override public void callStart(okhttp3.Call call) { start = now(); }
        @Override public void dnsStart(okhttp3.Call call, String host) { dnsAt = now(); }
        @Override public void dnsEnd(okhttp3.Call call, String host, List<java.net.InetAddress> addresses) {
            dns += now() - dnsAt;
        }
        @Override public void connectStart(okhttp3.Call call, java.net.InetSocketAddress address,
                                           java.net.Proxy proxy) {
            attempts++;
            connectAt = now();
            tlsAt = 0;
        }
        @Override public void secureConnectStart(okhttp3.Call call) {
            tlsAt = now();
            tcp += tlsAt - connectAt;
        }
        @Override public void secureConnectEnd(okhttp3.Call call, okhttp3.Handshake handshake) {
            tls += now() - tlsAt;
        }
        @Override public void connectFailed(okhttp3.Call call, java.net.InetSocketAddress address,
                                            java.net.Proxy proxy, okhttp3.Protocol protocol, IOException error) {
            failed++;
            if (tlsAt == 0) tcp += now() - connectAt;
        }
        @Override public void requestHeadersEnd(okhttp3.Call call, okhttp3.Request request) { sentAt = now(); }
        @Override public void responseHeadersEnd(okhttp3.Call call, okhttp3.Response response) {
            headersAt = now();
            wait += headersAt - sentAt;
        }
        @Override public void callEnd(okhttp3.Call call) { report("ok"); }
        @Override public void callFailed(okhttp3.Call call, IOException error) {
            report(error.getClass().getSimpleName());
        }
        private void report(String outcome) {
            long end = now();
            android.util.Log.i("TubePocket", "Phone bootstrap " + outcome + " total=" + (end - start)
                    + " dns=" + dns + " tcp=" + tcp + " tls=" + tls + " wait=" + wait
                    + " body=" + (headersAt == 0 ? 0 : end - headersAt)
                    + " attempts=" + attempts + " failed=" + failed);
        }
    }

    private OkHttpDownloader() {
        this.client = new OkHttpClient.Builder()
                .eventListenerFactory(call -> {
                    okhttp3.HttpUrl url = call.request().url();
                    return "www.youtube.com".equals(url.host()) && "/sw.js_data".equals(url.encodedPath())
                            ? new BootstrapTrace() : okhttp3.EventListener.NONE;
                })
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build();
    }

    @NonNull
    public static OkHttpDownloader getInstance() {
        OkHttpDownloader local = instance;
        if (local == null) {
            synchronized (OkHttpDownloader.class) {
                local = instance;
                if (local == null) {
                    local = new OkHttpDownloader();
                    instance = local;
                }
            }
        }
        return local;
    }

    @NonNull
    public OkHttpClient getClient() {
        return client;
    }

    @Override
    public Response execute(@NonNull Request request) throws IOException, ReCaptchaException {
        RelatedRead pending = RELATED.get();
        if (pending != null && pending.matches(request)) {
            Response result = pending.take();
            RELATED.remove();
            return result;
        }
        String method = request.httpMethod();
        byte[] dataToSend = request.dataToSend();

        RequestBody body = null;
        if (dataToSend != null) {
            body = RequestBody.create(dataToSend);
        } else if ("POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method)) {
            body = RequestBody.create(new byte[0]);
        }

        okhttp3.Request.Builder builder = new okhttp3.Request.Builder()
                .url(request.url())
                .method(method, body)
                .header("User-Agent", USER_AGENT);

        for (Map.Entry<String, List<String>> entry : request.headers().entrySet()) {
            String key = entry.getKey();
            List<String> values = entry.getValue();
            if (key == null || values == null) continue;
            builder.removeHeader(key);
            for (String value : values) {
                if (value != null) {
                    builder.addHeader(key, value);
                }
            }
        }

        LookupCancellation cancellation = CURRENT_LOOKUP.get();
        okhttp3.Call call = client.newCall(builder.build());
        okhttp3.HttpUrl target = call.request().url();
        if ("GET".equals(method) && "www.youtube.com".equals(target.host())
                && "/sw.js_data".equals(target.encodedPath())) {
            // Optional version discovery has a normal HTML fallback in NewPipe.
            // Never shorten timeouts for player, stream or media downloads.
            call.timeout().timeout(2500, TimeUnit.MILLISECONDS);
        }
        if (cancellation != null) cancellation.attach(call);
        boolean timed = ACTIVE_TIMED_PAGE_FETCHES.get() > 0;
        boolean sameWorker = Boolean.TRUE.equals(PAGE_FETCH_WORKER.get());
        long startedAt = timed ? android.os.SystemClock.elapsedRealtime() : 0L;
        long headersAt = 0L;
        int code = 0;
        try (okhttp3.Response response = call.execute()) {
            if (timed) {
                headersAt = android.os.SystemClock.elapsedRealtime();
                code = response.code();
            }
            if (response.code() == 429) {
                throw new ReCaptchaException("reCaptcha Challenge requested", request.url());
            }
            ResponseBody responseBody = response.body();
            String bodyString = responseBody != null ? responseBody.string() : "";
            String latestUrl = response.request().url().toString();
            if (PREPARING.get() != null && target.encodedPath().endsWith("/player")) {
                long beforeJoin = android.os.SystemClock.elapsedRealtime();
                RELATED.set(PREPARING.get().join());
                PREPARING.remove();
                android.util.Log.i("TubePocket", "Phone bootstrap join ms="
                        + (android.os.SystemClock.elapsedRealtime() - beforeJoin));
            }
            return new Response(
                    response.code(),
                    response.message(),
                    response.headers().toMultimap(),
                    bodyString,
                    latestUrl);
        } finally {
            if (cancellation != null) cancellation.finish(call);
            if (timed) {
                long finishedAt = android.os.SystemClock.elapsedRealtime();
                // Log fixed request categories only. Never log URLs, headers, or response data.
                android.util.Log.i("TubePocket", "Phone page request: type=" + requestKind(call.request().url())
                        + ", scope=" + (sameWorker ? "page-worker" : "overlapping-worker")
                        + ", code=" + code + ", headersMs=" + (headersAt == 0 ? -1 : headersAt - startedAt)
                        + ", totalMs=" + (finishedAt - startedAt)
                        + ", endFromBootMs=" + finishedAt);
            }
        }
    }
}