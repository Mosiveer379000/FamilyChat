package com.familychat.app;

import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * কথোপকথনের তালিকা + শেষে একটি footer ("No more conversation").
 * footer-এর উচ্চতা HomeActivity ঠিক করে: তালিকা এক পেজের কম হলে বাকি খালি জায়গা,
 * এক পেজের বেশি হলে 0 (তখন লেখা ও ধূসর লাইন কিছুই দেখা যায় না)।
 */
public class ConversationAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface Listener {
        void onChat(String uid);

        void onStory(String uid);
    }

    private static final int TYPE_ROW = 0;
    private static final int TYPE_FOOTER = 1;

    private final List<Conversation> list;
    private final String me;
    private final Listener listener;
    private int footerHeight = 0;

    public ConversationAdapter(List<Conversation> list, String me, Listener listener) {
        this.list = list;
        this.me = me;
        this.listener = listener;
    }

    public void setFooterHeight(int px) {
        if (px == footerHeight) return;
        footerHeight = px;
        notifyItemChanged(list.size());
    }

    @Override
    public int getItemViewType(int position) {
        return position == list.size() ? TYPE_FOOTER : TYPE_ROW;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inf = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_FOOTER) {
            return new FooterVH(inf.inflate(R.layout.item_conversation_footer, parent, false));
        }
        return new VH(inf.inflate(R.layout.item_conversation, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof FooterVH) {
            ViewGroup.LayoutParams lp = holder.itemView.getLayoutParams();
            lp.height = footerHeight;
            holder.itemView.setLayoutParams(lp);
            ((TextView) holder.itemView.findViewById(R.id.tvFooter))
                    .setText(list.isEmpty() ? "No conversation" : "No more conversation");
            return;
        }

        final VH h = (VH) holder;
        final Conversation c = list.get(position);
        h.uid = c.uid;
        h.hasStory = false;
        h.ring.setVisibility(View.INVISIBLE);
        h.tvName.setText("");
        h.tvLast.setText(c.preview(me));
        h.tvTime.setText(formatTime(c.lastTime));

        // নতুন মেসেজ (চ্যাট খুলে দেখা পর্যন্ত): নাম ও মেসেজ বোল্ড + সাদা, সময়ের নিচে ছোট নীল ডট
        int style = c.unread ? Typeface.BOLD : Typeface.NORMAL;
        h.tvName.setTypeface(Typeface.DEFAULT, style);
        h.tvLast.setTypeface(Typeface.DEFAULT, style);
        h.tvLast.setTextColor(ContextCompat.getColor(h.itemView.getContext(),
                c.unread ? R.color.chat_text : R.color.chat_text_sub));
        h.dot.setVisibility(c.unread ? View.VISIBLE : View.GONE);

        AvatarLoader.load(h.avatar, c.uid);
        ProfileCache.get(c.uid, p -> {
            if (c.uid.equals(h.uid)) h.tvName.setText(p.name);
        });
        StoryCache.check(c.uid, has -> {
            if (c.uid.equals(h.uid)) {
                h.hasStory = has;
                h.ring.setVisibility(has ? View.VISIBLE : View.INVISIBLE);
            }
        });

        h.itemView.setOnClickListener(v -> listener.onChat(c.uid));
        // ছবিতে চাপ: হিস্টোরি থাকলে হিস্টোরি, না থাকলে চ্যাট
        h.avatarBox.setOnClickListener(v -> {
            if (h.hasStory) listener.onStory(c.uid);
            else listener.onChat(c.uid);
        });
    }

    @Override
    public int getItemCount() {
        return list.size() + 1; // + footer
    }

    static String formatTime(long t) {
        if (t <= 0) return "";
        Calendar now = Calendar.getInstance();
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(t);
        Date d = new Date(t);
        boolean sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR);
        if (sameYear && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)) {
            return new SimpleDateFormat("h:mm a", Locale.US).format(d);
        }
        if (sameYear) return new SimpleDateFormat("MMM d", Locale.US).format(d);
        return new SimpleDateFormat("d/M/yy", Locale.US).format(d);
    }

    static class VH extends RecyclerView.ViewHolder {
        View avatarBox, ring, dot;
        ImageView avatar;
        TextView tvName, tvLast, tvTime;
        String uid;
        boolean hasStory;

        VH(View v) {
            super(v);
            avatarBox = v.findViewById(R.id.avatarBox);
            ring = v.findViewById(R.id.ring);
            avatar = v.findViewById(R.id.avatar);
            tvName = v.findViewById(R.id.tvName);
            tvLast = v.findViewById(R.id.tvLast);
            tvTime = v.findViewById(R.id.tvTime);
            dot = v.findViewById(R.id.dotUnread);
        }
    }

    static class FooterVH extends RecyclerView.ViewHolder {
        FooterVH(View v) {
            super(v);
        }
    }
}
