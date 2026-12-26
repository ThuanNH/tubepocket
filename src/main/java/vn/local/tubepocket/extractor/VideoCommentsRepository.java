package vn.local.tubepocket.extractor;

import android.os.Handler;
import android.os.Looper;
import android.text.Html;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.comments.CommentsInfo;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.extractor.stream.Description;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class VideoCommentsRepository {
    public enum Availability { AVAILABLE, DISABLED, LIVE_CHAT }

    public record Comment(String id, String author, String date, String text) {}

    public record Result(Availability availability, List<Comment> comments, @Nullable Page next) {}

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(
            2, 2, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(4), runnable -> {
                Thread thread = new Thread(runnable, "tp-comments");
                thread.setDaemon(true);
                return thread;
            });
    static { WORKER.allowCoreThreadTimeOut(true); }

    private VideoCommentsRepository() {}

    /** Fetches public comments using the app's existing extractor downloader, not account auth. */
    @NonNull
    public static Runnable load(@NonNull String videoId, @Nullable Page continuation,
            @NonNull YouTubeRepository.Callback<Result> callback) {
        AtomicBoolean cancelled = new AtomicBoolean();
        FutureTask<Void> task = new FutureTask<>(() -> {
            try {
                Result result = fetch(videoId, continuation);
                MAIN.post(() -> { if (!cancelled.get()) callback.onSuccess(result); });
            } catch (Exception error) {
                MAIN.post(() -> { if (!cancelled.get()) callback.onError(error); });
            }
            return null;
        });
        try {
            WORKER.execute(task);
        } catch (RejectedExecutionException busy) {
            MAIN.post(() -> { if (!cancelled.get()) callback.onError(busy); });
        }
        return () -> {
            cancelled.set(true);
            task.cancel(true);
            WORKER.remove(task);
        };
    }

    private static Result fetch(String videoId, @Nullable Page continuation) throws Exception {
        if (!videoId.matches("[A-Za-z0-9_-]{11}")) {
            throw new IllegalArgumentException("Invalid video ID");
        }
        String watchUrl = "https://www.youtube.com/watch?v=" + videoId;
        if (continuation == null) {
            CommentsInfo info = CommentsInfo.getInfo(ServiceList.YouTube, watchUrl);
            if (info.isLiveChat()) return unavailable(Availability.LIVE_CHAT);
            if (info.isCommentsDisabled()) return unavailable(Availability.DISABLED);
            return page(info.getRelatedItems(), info.getNextPage(), info.getErrors(), null);
        }
        InfoItemsPage<CommentsInfoItem> next =
                CommentsInfo.getMoreItems(ServiceList.YouTube, watchUrl, continuation);
        return page(next.getItems(), next.getNextPage(), next.getErrors(), continuation);
    }

    private static Result unavailable(Availability availability) {
        return new Result(availability, Collections.emptyList(), null);
    }

    private static Result page(List<CommentsInfoItem> items, @Nullable Page next,
            List<Throwable> errors, @Nullable Page requested) throws IOException {
        List<Comment> comments = new ArrayList<>(items.size());
        for (CommentsInfoItem item : items) {
            if (item == null) continue;
            Description description = item.getCommentText();
            if (description == null || description.content() == null) continue;
            String body = description.type() == Description.Type.HTML
                    ? Html.fromHtml(description.content(), Html.FROM_HTML_MODE_COMPACT).toString()
                    : description.content();
            body = body.trim();
            if (!body.isEmpty()) comments.add(new Comment(clean(item.getCommentId()),
                    clean(item.getUploaderName()), clean(item.getTextualUploadDate()), body));
        }
        if (comments.isEmpty() && errors != null && !errors.isEmpty()) {
            throw new IOException("Comment extraction failed", errors.get(0));
        }
        return new Result(Availability.AVAILABLE, Collections.unmodifiableList(comments),
                Page.isValid(next) && !samePage(next, requested) ? next : null);
    }

    private static boolean samePage(@Nullable Page first, @Nullable Page second) {
        return first == second || (first != null && second != null
                && Objects.equals(first.getUrl(), second.getUrl())
                && Objects.equals(first.getId(), second.getId())
                && Objects.equals(first.getIds(), second.getIds())
                && Arrays.equals(first.getBody(), second.getBody()));
    }

    private static String clean(@Nullable String text) {
        return text == null ? "" : text.trim();
    }
}
