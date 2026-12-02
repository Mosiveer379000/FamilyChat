package com.familychat.app;

import android.graphics.Color;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MessageAdapter extends RecyclerView.Adapter<MessageAdapter.VH> {

    public interface MediaHandler {
        void loadImage(String msgId, ImageView iv, boolean mine);

        void loadVideoThumb(String msgId, ImageView iv);

        void playVoice(String msgId, boolean mine);

        void playVideo(String msgId);
    }

    /** লাইক বোতামে চাপলে যে লেখা যায় (চ্যাটে বড় লাইক আইকন হয়ে বসে) */
    public static final String LIKE = "\uD83D\uDC4D";

    private final List<Message> list;
    private final String me;
    private final String other;
    private final MediaHandler handler;
    private String playingId = null;
    private long seenTime = 0;           // অন্যজন এই সময় পর্যন্ত চ্যাট দেখেছে
    private boolean otherHasStory = false;
    /** নিজের মেসেজে ট্যাপ করলে যেগুলোর সময় উপরে দেখানো হচ্ছে */
    private final Set<String> shownTime = new HashSet<>();

    public MessageAdapter(List<Message> list, String me, String other, MediaHandler handler) {
        this.list = list;
        this.me = me;
        this.other = other;
        this.handler = handler;
    }

    public void setPlayingId(String id) {
        this.playingId = id;
        notifyDataSetChanged();
    }

    public void setSeenTime(long t) {
        if (t == seenTime) return;
        seenTime = t;
        notifyDataSetChanged();
    }

    public void setOtherHasStory(boolean has) {
        if (has == otherHasStory) return;
        otherHasStory = has;
        notifyDataSetChanged();
    }

    /** "কতক্ষণ আগে" লেখা নতুন করে হিসাব করে (শেষ কিছু মেসেজ) */
    public void refreshAgo() {
        int n = list.size();
        if (n == 0) return;
        int count = Math.min(n, 30);
        notifyItemRangeChanged(n - count, count);
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_message, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        Message m = list.get(position);
        boolean mine = me != null && me.equals(m.senderId);
        h.root.setGravity(mine ? Gravity.END : Gravity.START);

        // তারিখ, সময়: 10.10.2026, 8:55 PM.
        // অন্যজনের মেসেজে সবসময় দেখাবে; নিজের মেসেজে শুধু ট্যাপ করলে
        String stamp = new SimpleDateFormat("dd.MM.yyyy, h:mm a", Locale.US).format(m.time) + ".";
        h.tvHeader.setText(stamp);
        LinearLayout.LayoutParams hp = (LinearLayout.LayoutParams) h.tvHeader.getLayoutParams();
        hp.gravity = mine ? Gravity.END : Gravity.START;
        h.tvHeader.setLayoutParams(hp);
        boolean showHead = !mine || (m.id != null && shownTime.contains(m.id));
        h.tvHeader.setVisibility(showHead ? View.VISIBLE : View.GONE);

        // নিজের মেসেজে একবার ট্যাপ = সময় দেখাও / লুকাও
        View.OnClickListener tap = null;
        if (mine && m.id != null) {
            tap = v -> {
                if (!shownTime.remove(m.id)) shownTime.add(m.id);
                h.tvHeader.setVisibility(shownTime.contains(m.id) ? View.VISIBLE : View.GONE);
            };
        }

        // অন্যজনের ছোট গোল ছবি
        if (mine) {
            h.avatarBox.setVisibility(View.GONE);
        } else {
            h.avatarBox.setVisibility(View.VISIBLE);
            h.ring.setVisibility(otherHasStory ? View.VISIBLE : View.INVISIBLE);
            AvatarLoader.load(h.avatar, other);
        }

        h.tvMsg.setOnClickListener(null);
        h.videoBox.setOnClickListener(null);
        h.ivImage.setOnClickListener(null);
        h.ivLike.setOnClickListener(null);
        h.tvAgo.setOnClickListener(tap);
        h.ivImage.setTag(m.id);
        h.ivVideo.setTag(m.id);

        h.tvMsg.setVisibility(View.GONE);
        h.ivImage.setVisibility(View.GONE);
        h.videoBox.setVisibility(View.GONE);
        h.ivLike.setVisibility(View.GONE);

        if ("image".equals(m.type)) {
            h.ivImage.setVisibility(View.VISIBLE);
            h.ivImage.setImageDrawable(null);
            handler.loadImage(m.id, h.ivImage, mine);
            h.ivImage.setOnClickListener(tap);
        } else if ("video".equals(m.type)) {
            h.videoBox.setVisibility(View.VISIBLE);
            h.ivVideo.setImageDrawable(null);
            h.tvVideoDur.setText(m.dur > 0 ? formatDur(m.dur) : "");
            handler.loadVideoThumb(m.id, h.ivVideo);
            h.videoBox.setOnClickListener(v -> handler.playVideo(m.id));
        } else if ("voice".equals(m.type)) {
            h.tvMsg.setVisibility(View.VISIBLE);
            boolean playing = m.id != null && m.id.equals(playingId);
            h.tvMsg.setText((playing ? "■  " : "▶  ") + "ভয়েস মেসেজ • " + m.dur + " সেকেন্ড");
            h.tvMsg.setOnClickListener(v -> handler.playVoice(m.id, mine));
            style(h, mine);
        } else if (LIKE.equals(m.text == null ? "" : m.text.trim())) {
            h.ivLike.setVisibility(View.VISIBLE);   // বাবল ছাড়া বড় লাইক
            h.ivLike.setOnClickListener(tap);
        } else {
            h.tvMsg.setVisibility(View.VISIBLE);
            h.tvMsg.setText(m.text);
            h.tvMsg.setOnClickListener(tap);
            style(h, mine);
        }

        // নিচে: কতক্ষণ আগে
        h.tvAgo.setText(m.waiting ? "\u23F3 পাঠানোর অপেক্ষায়…" : ago(m.time));

        // Seen: আমার শেষ পাঠানো মেসেজ, অন্যজন দেখে থাকলে
        boolean showSeen = mine && position == lastMinePosition() && seenTime >= m.time && seenTime > 0;
        h.seenBox.setVisibility(showSeen ? View.VISIBLE : View.GONE);
        if (showSeen) AvatarLoader.load(h.seenAvatar, other);
    }

    private int lastMinePosition() {
        for (int i = list.size() - 1; i >= 0; i--) {
            if (me != null && me.equals(list.get(i).senderId)) return i;
        }
        return -1;
    }

    private void style(VH h, boolean mine) {
        h.tvMsg.setBackgroundResource(mine ? R.drawable.bg_bubble_sent : R.drawable.bg_bubble_received);
        h.tvMsg.setTextColor(mine ? Color.WHITE : Color.BLACK);
    }

    static String formatDur(long sec) {
        return (sec / 60) + ":" + (sec % 60 < 10 ? "0" : "") + (sec % 60);
    }

    /** just now! / 2 mins / 3 hours / 2 days (৭ দিনের পর খালি — তারিখ তো উপরেই আছে) */
    static String ago(long t) {
        long d = System.currentTimeMillis() - t;
        if (d < 0) d = 0;
        long min = d / 60000;
        if (min < 1) return "just now!";
        if (min < 60) return min + (min == 1 ? " min" : " mins");
        long hr = min / 60;
        if (hr < 24) return hr + (hr == 1 ? " hour" : " hours");
        long day = hr / 24;
        if (day < 7) return day + (day == 1 ? " day" : " days");
        return "";
    }

    @Override
    public int getItemCount() {
        return list.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        LinearLayout root;
        View avatarBox, ring, videoBox, seenBox;
        ImageView avatar, ivImage, ivVideo, ivLike, seenAvatar;
        TextView tvHeader, tvMsg, tvAgo, tvVideoDur;

        VH(View v) {
            super(v);
            root = v.findViewById(R.id.root);
            avatarBox = v.findViewById(R.id.avatarBox);
            ring = v.findViewById(R.id.ring);
            avatar = v.findViewById(R.id.avatar);
            tvHeader = v.findViewById(R.id.tvHeader);
            tvMsg = v.findViewById(R.id.tvMsg);
            ivImage = v.findViewById(R.id.ivImage);
            videoBox = v.findViewById(R.id.videoBox);
            ivVideo = v.findViewById(R.id.ivVideo);
            tvVideoDur = v.findViewById(R.id.tvVideoDur);
            ivLike = v.findViewById(R.id.ivLike);
            tvAgo = v.findViewById(R.id.tvAgo);
            seenBox = v.findViewById(R.id.seenBox);
            seenAvatar = v.findViewById(R.id.seenAvatar);

            // গোল কোণা: XML-এ android:clipToOutline public নয়, তাই Java থেকে সেট করা হলো
            ivImage.setClipToOutline(true);
            videoBox.setClipToOutline(true);

            // ছবি/ভিডিওর সাইজ স্ক্রিন অনুযায়ী (স্ক্রিনের প্রায় ৭০% চওড়া, উচ্চতা ছবির অনুপাতে)
            DisplayMetrics dm = v.getResources().getDisplayMetrics();
            int w = Math.min((int) (dm.widthPixels * 0.70f), (int) (300 * dm.density));
            int maxH = (int) (dm.heightPixels * 0.55f);
            int minH = (int) (w * 0.75f);

            ViewGroup.LayoutParams ip = ivImage.getLayoutParams();
            ip.width = w;
            ivImage.setLayoutParams(ip);
            ivImage.setMaxHeight(maxH);
            ivImage.setMinimumHeight(minH);

            ViewGroup.LayoutParams vp = ivVideo.getLayoutParams();
            vp.width = w;
            ivVideo.setLayoutParams(vp);
            ivVideo.setMaxHeight(maxH);
            ivVideo.setMinimumHeight(minH);
        }
    }
}
