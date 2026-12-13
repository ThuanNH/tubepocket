package vn.local.tubepocket.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;

import java.util.ArrayList;
import java.util.List;

import vn.local.tubepocket.R;
import vn.local.tubepocket.data.PlaylistItem;

public final class PlaylistAdapter extends RecyclerView.Adapter<PlaylistAdapter.Holder> {
    public interface Listener {
        void onPlaylistClick(@NonNull PlaylistItem item);
    }

    private final List<PlaylistItem> items = new ArrayList<>();
    private final Listener listener;

    public PlaylistAdapter(@NonNull Listener listener) {
        this.listener = listener;
    }

    public void setItems(@NonNull List<PlaylistItem> newItems) {
        this.items.clear();
        this.items.addAll(newItems);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_playlist, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        PlaylistItem item = items.get(position);
        holder.title.setText(item.title);
        holder.subtitle.setText(item.subtitle);

        if (item.thumbnailUrl != null && !item.thumbnailUrl.isEmpty()) {
            Glide.with(holder.thumbnail)
                    .load(item.thumbnailUrl)
                    .centerCrop()
                    .into(holder.thumbnail);
        } else {
            holder.thumbnail.setImageResource(android.R.drawable.ic_menu_agenda);
        }

        holder.itemView.setOnClickListener(v -> listener.onPlaylistClick(item));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView thumbnail;
        final TextView title;
        final TextView subtitle;

        Holder(@NonNull View itemView) {
            super(itemView);
            thumbnail = itemView.findViewById(R.id.playlist_thumbnail);
            title = itemView.findViewById(R.id.playlist_title);
            subtitle = itemView.findViewById(R.id.playlist_subtitle);
        }
    }
}
