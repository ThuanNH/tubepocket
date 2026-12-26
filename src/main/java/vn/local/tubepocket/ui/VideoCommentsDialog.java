package vn.local.tubepocket.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;

import org.schabi.newpipe.extractor.Page;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import vn.local.tubepocket.R;
import vn.local.tubepocket.extractor.VideoCommentsRepository;
import vn.local.tubepocket.extractor.VideoCommentsRepository.Comment;
import vn.local.tubepocket.extractor.VideoCommentsRepository.Result;
import vn.local.tubepocket.extractor.YouTubeRepository;

final class VideoCommentsDialog {
    private final String videoId;
    private final Supplier<String> playingVideoId;
    private final Consumer<VideoCommentsDialog> onClosed;
    private final CommentsRequestGate gate;
    @Nullable private final BottomSheetDialog dialog;
    @Nullable private final ViewGroup dock;
    private final View content;
    private final ProgressBar loading;
    private final TextView status;
    private final MaterialButton action;
    private final RecyclerView list;
    private final CommentAdapter adapter = new CommentAdapter();
    private final Set<String> seenIds = new HashSet<>();
    @Nullable private Page nextPage;
    @Nullable private Runnable cancelRequest;
    private boolean closed;

    VideoCommentsDialog(@NonNull AppCompatActivity activity, @NonNull String videoId,
            @NonNull Supplier<String> playingVideoId,
            @Nullable ViewGroup dock,
            @NonNull Consumer<VideoCommentsDialog> onClosed) {
        this.videoId = videoId;
        this.playingVideoId = playingVideoId;
        this.onClosed = onClosed;
        this.gate = new CommentsRequestGate(videoId);
        this.dock = dock;
        dialog = dock == null ? new BottomSheetDialog(activity) : null;
        content = LayoutInflater.from(activity).inflate(R.layout.tp_video_comments, dock, false);
        if (dialog != null) {
            dialog.setTitle(R.string.tp_comments);
            dialog.setContentView(content);
            dialog.setOnDismissListener(ignored -> release());
        } else {
            content.setBackgroundResource(R.drawable.tp_comments_dock_surface);
            ViewCompat.setAccessibilityPaneTitle(content, activity.getString(R.string.tp_comments));
        }
        loading = content.findViewById(R.id.comments_loading);
        status = content.findViewById(R.id.comments_status);
        action = content.findViewById(R.id.comments_action);
        list = content.findViewById(R.id.comments_list);
        list.setLayoutManager(new LinearLayoutManager(activity));
        list.setAdapter(adapter);
        if (dock != null) {
            list.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            list.setNestedScrollingEnabled(false);
        } else {
            int windowHeight = activity.getWindow().getDecorView().getHeight();
            int listLimit = Math.round(352 * activity.getResources().getDisplayMetrics().density);
            if (windowHeight > 0) listLimit = Math.min(listLimit, Math.round(windowHeight * 0.48f));
            ViewGroup.LayoutParams params = list.getLayoutParams();
            params.height = listLimit;
            list.setLayoutParams(params);
        }
        content.findViewById(R.id.comments_close).setOnClickListener(v -> dismiss());
        action.setOnClickListener(v -> load(nextPage));
    }

    void show() {
        if (dock != null) {
            dock.addView(content, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            dock.setVisibility(View.VISIBLE);
        } else if (dialog != null) {
            dialog.getBehavior().setSkipCollapsed(true);
            dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
            dialog.show();
        }
        load(null);
    }

    boolean isDocked() {
        return dock != null;
    }

    void dismissUnless(@Nullable String currentVideoId) {
        if (!gate.matches(currentVideoId)) dismiss();
    }

    void dismiss() {
        release();
        if (dialog != null) dialog.dismiss();
        if (dock != null) {
            dock.removeView(content);
            dock.setVisibility(View.GONE);
        }
    }

    private void release() {
        if (closed) return;
        closed = true;
        gate.close();
        if (cancelRequest != null) cancelRequest.run();
        cancelRequest = null;
        onClosed.accept(this);
    }

    private void load(@Nullable Page page) {
        CommentsRequestGate.Request request = gate.begin(playingVideoId.get());
        if (request == null) return;
        loading.setVisibility(View.VISIBLE);
        action.setVisibility(View.GONE);
        showStatus(page == null ? R.string.tp_comments_loading : R.string.tp_comments_loading_more);
        cancelRequest = VideoCommentsRepository.load(videoId, page, new YouTubeRepository.Callback<>() {
            @Override public void onSuccess(@NonNull Result result) {
                if (finish(request)) display(result);
            }

            @Override public void onError(@NonNull Throwable error) {
                if (!finish(request)) return;
                showStatus(page == null ? R.string.tp_comments_error : R.string.tp_comments_more_error);
                showAction(R.string.tp_comments_retry);
            }
        });
    }

    private boolean finish(CommentsRequestGate.Request request) {
        String current = playingVideoId.get();
        if (!gate.matches(current)) {
            dismiss();
            return false;
        }
        if (!gate.complete(request, current)) return false;
        cancelRequest = null;
        loading.setVisibility(View.GONE);
        return true;
    }

    private void display(Result result) {
        nextPage = result.next();
        if (result.availability() != VideoCommentsRepository.Availability.AVAILABLE) {
            showStatus(result.availability() == VideoCommentsRepository.Availability.DISABLED
                    ? R.string.tp_comments_disabled : R.string.tp_comments_live_chat);
            return;
        }
        int previousSize = adapter.getItemCount();
        for (Comment comment : result.comments()) {
            if (comment.id().isEmpty() || seenIds.add(comment.id())) adapter.comments.add(comment);
        }
        int size = adapter.getItemCount();
        if (size > previousSize) adapter.notifyItemRangeInserted(previousSize, size - previousSize);
        list.setVisibility(size > 0 ? View.VISIBLE : View.GONE);
        if (size == 0) showStatus(nextPage == null ? R.string.tp_comments_empty : R.string.tp_comments_empty_page);
        else status.setVisibility(View.GONE);
        if (nextPage != null) showAction(R.string.tp_comments_load_more);
    }

    private void showStatus(int text) {
        status.setText(text);
        status.setVisibility(View.VISIBLE);
    }

    private void showAction(int text) {
        action.setText(text);
        action.setVisibility(View.VISIBLE);
    }

    private static final class CommentAdapter extends RecyclerView.Adapter<CommentHolder> {
        private final List<Comment> comments = new ArrayList<>();

        @NonNull @Override public CommentHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new CommentHolder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.tp_video_comment, parent, false));
        }

        @Override public void onBindViewHolder(@NonNull CommentHolder holder, int index) {
            Comment comment = comments.get(index);
            if (comment.author().isEmpty()) holder.author.setText(R.string.tp_comments_unknown_author);
            else holder.author.setText(comment.author());
            holder.date.setText(comment.date());
            holder.date.setVisibility(comment.date().isEmpty() ? View.GONE : View.VISIBLE);
            holder.text.setText(comment.text());
        }

        @Override public int getItemCount() { return comments.size(); }
    }

    private static final class CommentHolder extends RecyclerView.ViewHolder {
        final TextView author;
        final TextView date;
        final TextView text;

        CommentHolder(View row) {
            super(row);
            author = row.findViewById(R.id.comment_author);
            date = row.findViewById(R.id.comment_date);
            text = row.findViewById(R.id.comment_text);
        }
    }
}
