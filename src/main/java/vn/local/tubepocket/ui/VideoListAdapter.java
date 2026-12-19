package vn.local.tubepocket.ui;

import android.graphics.Rect;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ViewTreeLifecycleOwner;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;

import vn.local.tubepocket.R;
import vn.local.tubepocket.data.VideoItem;
import vn.local.tubepocket.extractor.ExtractedVideo;
import vn.local.tubepocket.extractor.YouTubeRepository;
import vn.local.tubepocket.extractor.ListMetadataWork;

public final class VideoListAdapter extends RecyclerView.Adapter<VideoListAdapter.Holder> {
    public interface Listener {
        void onItemClick(@NonNull VideoItem item);
        void onActionClick(@NonNull VideoItem item);
        void onTitleClick(@NonNull View anchor, @NonNull VideoItem item);
        default void onItemLongClick(@NonNull VideoItem item) {}
    }

    private static final Object PAYLOAD_STATS = new Object();
    private static final Object PAYLOAD_TITLE = new Object();

    private final List<VideoItem> items = new ArrayList<>();
    private final Listener listener;
    private String actionLabel = "+ Queue";
    @Nullable private String titleTranslateLangCode;
    private static final long ROW_SETTLE_MS = 350L;
    private final HashSet<Holder> attachedRows = new HashSet<>();
    private final Rect visibleArea = new Rect();
    @Nullable private RecyclerView recycler;
    @Nullable private LifecycleOwner lifecycleOwner;
    @Nullable private ViewTreeObserver treeObserver;
    private boolean metadataAvailable;
    private final LifecycleEventObserver lifecycleObserver = (source, event) -> updateMetadataAvailability();
    private final ViewTreeObserver.OnGlobalLayoutListener layoutObserver = this::updateMetadataAvailability;
    private final RecyclerView.OnScrollListener scrollObserver = new RecyclerView.OnScrollListener() {
        @Override public void onScrollStateChanged(@NonNull RecyclerView view, int newState) {
            updateMetadataAvailability();
        }

        @Override public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
            if (metadataAvailable && view.getScrollState() == RecyclerView.SCROLL_STATE_IDLE) {
                for (Holder row : attachedRows) {
                    if (!isVisible(row)) cancelVisibleMetadata(row);
                    else if (row.metadataPending == null && row.metadataAttempt == null)
                        scheduleVisibleMetadata(row);
                }
            }
        }
    };
    private final View.OnAttachStateChangeListener attachmentObserver =
            new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View v) { observeWindow(); }

        @Override public void onViewDetachedFromWindow(View v) {
            stopObservingWindow();
            metadataAvailable = false;
            cancelAllVisibleMetadata();
        }
    };

    public VideoListAdapter(@NonNull Listener listener) {
        this.listener = listener;
    }

    public void setItems(@NonNull List<VideoItem> newItems, @NonNull String actionLabel) {
        if (items.equals(newItems) && this.actionLabel.equals(actionLabel)) {
            return;
        }
        int oldCount = this.items.size();
        if (newItems.size() > oldCount && this.actionLabel.equals(actionLabel)
                && newItems.subList(0, oldCount).equals(this.items)) {
            this.items.addAll(newItems.subList(oldCount, newItems.size()));
            notifyItemRangeInserted(oldCount, newItems.size() - oldCount);
            return;
        }
        cancelAllVisibleMetadata();
        this.items.clear();
        this.items.addAll(newItems);
        this.actionLabel = actionLabel;
        notifyDataSetChanged();
    }

    public void refreshAllStats() {
        if (!items.isEmpty()) {
            notifyItemRangeChanged(0, items.size(), PAYLOAD_STATS);
        }
    }

    public void setTitleTranslationLang(@Nullable String langCode) {
        String normalized = (langCode != null && !langCode.trim().isEmpty())
                ? langCode.trim() : null;
        if (normalized == null ? titleTranslateLangCode == null
                : normalized.equals(titleTranslateLangCode)) {
            return;
        }
        this.titleTranslateLangCode = normalized;
        for (Holder row : attachedRows) scheduleVisibleMetadata(row);
        if (!items.isEmpty()) {
            notifyItemRangeChanged(0, items.size(), PAYLOAD_TITLE);
        }
    }


    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_video, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position, @NonNull List<Object> payloads) {
        if (!payloads.isEmpty()) {
            VideoItem item = items.get(position);
            for (Object p : payloads) {
                if (p == PAYLOAD_TITLE) {
                    bindTitle(holder, item);
                } else {
                    bindStats(holder, item);
                }
            }
            return;
        }
        onBindViewHolder(holder, position);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        cancelVisibleMetadata(holder);
        VideoItem item = items.get(position);
        bindTitle(holder, item);
        holder.uploader.setText(item.uploader);
        String duration = item.formattedDuration();
        holder.duration.setText(duration);
        holder.duration.setVisibility(duration.isEmpty() ? View.GONE : View.VISIBLE);
        holder.action.setText(actionLabel);
        bindStats(holder, item);

        Glide.with(holder.thumbnail)
                .load(item.thumbnailUrl)
                .centerCrop()
                .into(holder.thumbnail);

        holder.itemView.setOnClickListener(v -> listener.onItemClick(item));
        holder.title.setOnClickListener(v -> listener.onTitleClick(v, item));
        holder.title.setOnLongClickListener(v -> holder.itemView.performLongClick());
        holder.itemView.setOnLongClickListener(v -> {
            listener.onItemLongClick(item);
            return true;
        });
        holder.action.setOnClickListener(v -> listener.onActionClick(item));
        if (holder.itemView.isAttachedToWindow()) scheduleVisibleMetadata(holder);
    }

    private void bindTitle(@NonNull Holder holder, @NonNull VideoItem item) {
        String translated = YouTubeRepository.getCachedTitleTranslation(item.title, titleTranslateLangCode);
        String display = translated != null ? translated : item.title;
        if (!android.text.TextUtils.equals(holder.title.getText(), display)) holder.title.setText(display);
    }

    private void bindStats(@NonNull Holder holder, @NonNull VideoItem item) {
        String videoId = item.extractVideoId();
        YouTubeRepository.VideoStats cached = YouTubeRepository.getCachedStats(videoId);
        String date = (cached != null && cached.uploadDateTime != null)
                ? cached.uploadDateTime : item.uploadDateText;
        List<String> parts = new ArrayList<>(3);
        if (date != null && !date.isEmpty()) parts.add(date);
        if (cached != null && cached.likes >= 0) {
            parts.add(ExtractedVideo.formatCompactCount(cached.likes) + " likes");
        }
        if (cached != null && cached.dislikes >= 0) {
            parts.add(ExtractedVideo.formatCompactCount(cached.dislikes) + " dislikes");
        }
        holder.stats.setText(String.join(" • ", parts));
        holder.ageBadge.setVisibility(
                cached != null && cached.ageRestricted ? View.VISIBLE : View.GONE);

    }

    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView view) {
        super.onAttachedToRecyclerView(view);
        recycler = view;
        view.addOnScrollListener(scrollObserver);
        view.addOnAttachStateChangeListener(attachmentObserver);
        if (view.isAttachedToWindow()) observeWindow();
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView view) {
        view.removeOnScrollListener(scrollObserver);
        view.removeOnAttachStateChangeListener(attachmentObserver);
        stopObservingWindow();
        metadataAvailable = false;
        cancelAllVisibleMetadata();
        attachedRows.clear();
        recycler = null;
        super.onDetachedFromRecyclerView(view);
    }

    private void observeWindow() {
        RecyclerView view = recycler;
        if (view == null) return;
        stopObservingWindow();
        treeObserver = view.getViewTreeObserver();
        treeObserver.addOnGlobalLayoutListener(layoutObserver);
        lifecycleOwner = ViewTreeLifecycleOwner.get(view);
        if (lifecycleOwner != null) lifecycleOwner.getLifecycle().addObserver(lifecycleObserver);
        updateMetadataAvailability();
    }

    private void stopObservingWindow() {
        if (treeObserver != null && treeObserver.isAlive())
            treeObserver.removeOnGlobalLayoutListener(layoutObserver);
        treeObserver = null;
        if (lifecycleOwner != null) lifecycleOwner.getLifecycle().removeObserver(lifecycleObserver);
        lifecycleOwner = null;
    }

    private void updateMetadataAvailability() {
        RecyclerView view = recycler;
        boolean available = view != null && view.isAttachedToWindow() && view.isShown()
                && view.getWindowVisibility() == View.VISIBLE
                && view.getScrollState() == RecyclerView.SCROLL_STATE_IDLE
                && (lifecycleOwner == null
                    || lifecycleOwner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED));
        if (available == metadataAvailable) return;
        metadataAvailable = available;
        if (!available) cancelAllVisibleMetadata();
        else for (Holder row : attachedRows) scheduleVisibleMetadata(row);
    }

    @Override
    public void onViewAttachedToWindow(@NonNull Holder holder) {
        super.onViewAttachedToWindow(holder);
        attachedRows.add(holder);
        scheduleVisibleMetadata(holder);
    }

    @Override
    public void onViewDetachedFromWindow(@NonNull Holder holder) {
        attachedRows.remove(holder);
        cancelVisibleMetadata(holder);
        super.onViewDetachedFromWindow(holder);
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        attachedRows.remove(holder);
        cancelVisibleMetadata(holder);
        super.onViewRecycled(holder);
    }

    private void cancelAllVisibleMetadata() {
        for (Holder row : attachedRows) cancelVisibleMetadata(row);
    }

    private void cancelVisibleMetadata(@NonNull Holder holder) {
        if (holder.metadataPending != null) holder.itemView.removeCallbacks(holder.metadataPending);
        holder.metadataPending = null;
        holder.metadataAttempt = null;
        if (holder.titleWork != null) holder.titleWork.cancel();
        if (holder.voteWork != null) holder.voteWork.cancel();
        holder.titleWork = null;
        holder.voteWork = null;
    }

    private boolean isVisible(@NonNull Holder holder) {
        View row = holder.itemView;
        return row.isAttachedToWindow() && row.isShown() && row.getWindowVisibility() == View.VISIBLE
                && row.getWidth() > 0 && row.getHeight() > 0 && row.getGlobalVisibleRect(visibleArea)
                && visibleArea.height() * 4 >= row.getHeight()
                && visibleArea.width() * 4 >= row.getWidth();
    }

    private boolean isCurrent(@NonNull Holder holder, @NonNull VideoItem item, Object attempt) {
        int position = holder.getBindingAdapterPosition();
        return metadataAvailable && holder.metadataAttempt == attempt && attachedRows.contains(holder)
                && isVisible(holder) && position >= 0 && position < items.size() && items.get(position) == item;
    }

    private void scheduleVisibleMetadata(@NonNull Holder holder) {
        cancelVisibleMetadata(holder);
        if (!metadataAvailable || !attachedRows.contains(holder)) return;
        holder.metadataPending = () -> {
            holder.metadataPending = null;
            int position = holder.getBindingAdapterPosition();
            if (position < 0 || position >= items.size()) return;
            VideoItem item = items.get(position);
            Object attempt = new Object();
            holder.metadataAttempt = attempt;
            if (!isCurrent(holder, item, attempt)) {
                holder.metadataAttempt = null;
                return;
            }
            String lang = titleTranslateLangCode;
            // A previously cancelled row may have been populated by another visible row/current video.
            bindTitle(holder, item);
            if (lang != null && YouTubeRepository.getCachedTitleTranslation(item.title, lang) == null) {
                holder.titleWork = YouTubeRepository.fetchListTitleTranslation(item.title, lang, () -> {
                    if (isCurrent(holder, item, attempt) && lang.equals(titleTranslateLangCode))
                        bindTitle(holder, item);
                });
            }
            String id = item.extractVideoId();
            YouTubeRepository.VideoStats cached = YouTubeRepository.getCachedStats(id);
            bindStats(holder, item);
            if (id != null && (cached == null || !cached.dislikesChecked)) {
                holder.voteWork = YouTubeRepository.fetchVotesForList(id, () -> {
                    if (isCurrent(holder, item, attempt)) bindStats(holder, item);
                });
            }
        };
        holder.itemView.postDelayed(holder.metadataPending, ROW_SETTLE_MS);
    }

    @NonNull
    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        @Nullable Runnable metadataPending;
        @Nullable Object metadataAttempt;
        @Nullable ListMetadataWork.Ticket titleWork;
        @Nullable ListMetadataWork.Ticket voteWork;
        final ImageView thumbnail;
        final TextView duration;
        final TextView title;
        final TextView uploader;
        final TextView stats;
        final TextView ageBadge;
        final MaterialButton action;

        Holder(@NonNull View itemView) {
            super(itemView);
            thumbnail = itemView.findViewById(R.id.item_thumbnail);
            duration = itemView.findViewById(R.id.item_duration);
            title = itemView.findViewById(R.id.item_title);
            uploader = itemView.findViewById(R.id.item_uploader);
            stats = itemView.findViewById(R.id.item_stats);
            ageBadge = itemView.findViewById(R.id.item_age_badge);
            action = itemView.findViewById(R.id.item_action);
        }
    }
}
