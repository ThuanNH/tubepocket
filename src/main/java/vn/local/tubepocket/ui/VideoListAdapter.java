package vn.local.tubepocket.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;

import vn.local.tubepocket.R;
import vn.local.tubepocket.data.VideoItem;
import vn.local.tubepocket.extractor.ExtractedVideo;
import vn.local.tubepocket.extractor.YouTubeRepository;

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
        if (!items.isEmpty()) {
            notifyItemRangeChanged(0, items.size(), PAYLOAD_TITLE);
        }
    }

    private void notifyTitleUpdated(@NonNull String originalTitle) {
        for (int i = 0; i < items.size(); i++) {
            if (originalTitle.equals(items.get(i).title)) {
                notifyItemChanged(i, PAYLOAD_TITLE);
            }
        }
    }

    private void notifyVideoIdUpdated(@NonNull String videoId) {
        for (int i = 0; i < items.size(); i++) {
            if (videoId.equals(items.get(i).extractVideoId())) {
                notifyItemChanged(i, PAYLOAD_STATS);
            }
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
        if (holder.itemView.isAttachedToWindow()) scheduleVisibleVotes(holder);
    }

    private void bindTitle(@NonNull Holder holder, @NonNull VideoItem item) {
        if (titleTranslateLangCode == null) {
            holder.title.setText(item.title);
            return;
        }
        String translated = YouTubeRepository.getCachedTitleTranslation(
                item.title, titleTranslateLangCode);
        if (translated != null) {
            holder.title.setText(translated);
        } else {
            holder.title.setText(item.title);
            final String targetLang = titleTranslateLangCode;
            YouTubeRepository.fetchTitleTranslation(
                    item.title, targetLang, () -> notifyTitleUpdated(item.title));
        }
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
    public void onViewAttachedToWindow(@NonNull Holder holder) {
        super.onViewAttachedToWindow(holder);
        scheduleVisibleVotes(holder);
    }

    @Override
    public void onViewDetachedFromWindow(@NonNull Holder holder) {
        cancelVisibleVotes(holder);
        super.onViewDetachedFromWindow(holder);
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        cancelVisibleVotes(holder);
        super.onViewRecycled(holder);
    }

    private void cancelVisibleVotes(@NonNull Holder holder) {
        if (holder.pendingVotes != null) {
            holder.itemView.removeCallbacks(holder.pendingVotes);
            holder.pendingVotes = null;
        }
    }

    private void scheduleVisibleVotes(@NonNull Holder holder) {
        cancelVisibleVotes(holder);
        holder.pendingVotes = () -> {
            holder.pendingVotes = null;
            if (!holder.itemView.isAttachedToWindow() || !holder.itemView.isShown()
                    || holder.itemView.getWindowVisibility() != View.VISIBLE) return;
            int position = holder.getBindingAdapterPosition();
            if (position == RecyclerView.NO_POSITION || position >= items.size()) return;
            String id = items.get(position).extractVideoId();
            if (id == null) return;
            YouTubeRepository.VideoStats cached = YouTubeRepository.getCachedStats(id);
            if (cached == null || !cached.dislikesChecked) {
                YouTubeRepository.fetchVotesForList(id, () -> notifyVideoIdUpdated(id));
            }
        };
        holder.itemView.postDelayed(holder.pendingVotes, 240L);
    }

    @NonNull
    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        @Nullable Runnable pendingVotes;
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
