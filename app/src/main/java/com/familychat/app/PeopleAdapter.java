package com.familychat.app;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;
import java.util.Map;

/** People ট্যাবের Friends তালিকা: ছবি, নাম, অনলাইন ডট / "5m" ব্যাজ। চাপলে কনভারসেশন খোলে। */
public class PeopleAdapter extends RecyclerView.Adapter<PeopleAdapter.VH> {

    public interface Listener {
        void onPerson(String uid);
    }

    private final List<String> uids;
    private final Map<String, String> names;
    private final Map<String, Boolean> online;
    private final Map<String, Long> lastActive;
    private final Listener listener;

    public PeopleAdapter(List<String> uids, Map<String, String> names, Map<String, Boolean> online,
                         Map<String, Long> lastActive, Listener listener) {
        this.uids = uids;
        this.names = names;
        this.online = online;
        this.lastActive = lastActive;
        this.listener = listener;
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new VH(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_person, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        final String uid = uids.get(position);
        AvatarLoader.load(h.avatar, uid);
        String n = names.get(uid);
        h.tvName.setText(n == null ? "" : n);

        h.dot.setVisibility(View.GONE);
        h.badge.setVisibility(View.GONE);
        h.tvSub.setVisibility(View.GONE);

        if (Boolean.TRUE.equals(online.get(uid))) {
            // অনলাইন: ছবির ডানে নিচে সবুজ গোল + "Active now"
            h.dot.setVisibility(View.VISIBLE);
            h.tvSub.setText("Active now");
            h.tvSub.setTextColor(h.itemView.getResources().getColor(R.color.chat_online));
            h.tvSub.setVisibility(View.VISIBLE);
        } else {
            // অফলাইন: ছোট করে "5 min ago", "30 min ago", "1 hour ago"...
            Long la = lastActive.get(uid);
            if (la != null && la > 0) {
                h.tvSub.setText(ago(la));
                h.tvSub.setTextColor(h.itemView.getResources().getColor(R.color.chat_text_sub));
                h.tvSub.setVisibility(View.VISIBLE);
            }
        }
        h.itemView.setOnClickListener(v -> listener.onPerson(uid));
    }

    static String ago(long t) {
        long mins = Math.max(0, (System.currentTimeMillis() - t) / 60000);
        if (mins < 1) return "Just now";
        if (mins < 60) return mins + " min ago";
        long h = mins / 60;
        if (h < 24) return h + (h == 1 ? " hour ago" : " hours ago");
        long d = h / 24;
        return d + (d == 1 ? " day ago" : " days ago");
    }

    @Override
    public int getItemCount() {
        return uids.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        ImageView avatar;
        View dot;
        TextView badge, tvName, tvSub;

        VH(View v) {
            super(v);
            avatar = v.findViewById(R.id.avatar);
            dot = v.findViewById(R.id.dot);
            badge = v.findViewById(R.id.badge);
            tvName = v.findViewById(R.id.tvName);
            tvSub = v.findViewById(R.id.tvSub);
        }
    }
}
