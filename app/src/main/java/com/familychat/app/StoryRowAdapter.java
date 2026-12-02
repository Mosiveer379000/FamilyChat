package com.familychat.app;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

/** উপরের আনুভূমিক গোল প্রোফাইল সারি (হাইলাইট করা মানুষ) */
public class StoryRowAdapter extends RecyclerView.Adapter<StoryRowAdapter.VH> {

    public interface Listener {
        void onTap(String uid, boolean hasStory);
    }

    private final List<String> uids;
    private final Listener listener;

    public StoryRowAdapter(List<String> uids, Listener listener) {
        this.uids = uids;
        this.listener = listener;
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_story, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        final String uid = uids.get(position);
        h.uid = uid;
        h.hasStory = false;
        h.ring.setVisibility(View.INVISIBLE);
        h.tvName.setText("");

        AvatarLoader.load(h.avatar, uid);
        ProfileCache.get(uid, p -> {
            if (uid.equals(h.uid)) {
                String first = p.name.trim().split("\\s+")[0];
                h.tvName.setText(first);
            }
        });
        StoryCache.check(uid, has -> {
            if (uid.equals(h.uid)) {
                h.hasStory = has;
                h.ring.setVisibility(has ? View.VISIBLE : View.INVISIBLE);
            }
        });

        h.itemView.setOnClickListener(v -> listener.onTap(uid, h.hasStory));
    }

    @Override
    public int getItemCount() {
        return uids.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        View ring;
        ImageView avatar;
        TextView tvName;
        String uid;
        boolean hasStory;

        VH(View v) {
            super(v);
            ring = v.findViewById(R.id.ring);
            avatar = v.findViewById(R.id.avatar);
            tvName = v.findViewById(R.id.tvName);
        }
    }
}
