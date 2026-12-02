package com.familychat.app;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** সার্চের ফলাফল: "People" (নাম মিললে) ও "Messages" (লেখা মিললে) দুই ভাগে */
public class SearchAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface Listener {
        void onOpen(String uid);
    }

    public static class Item {
        static final int HEADER = 0, PERSON = 1, MESSAGE = 2;
        final int kind;
        final String uid, text;

        private Item(int kind, String uid, String text) {
            this.kind = kind;
            this.uid = uid;
            this.text = text;
        }

        public static Item header(String title) {
            return new Item(HEADER, null, title);
        }

        public static Item person(String uid) {
            return new Item(PERSON, uid, null);
        }

        public static Item message(String uid, String text) {
            return new Item(MESSAGE, uid, text);
        }
    }

    private final List<Item> items;
    private final Map<String, String> names;
    private final Listener listener;
    private String query = "";

    public SearchAdapter(List<Item> items, Map<String, String> names, Listener listener) {
        this.items = items;
        this.names = names;
        this.listener = listener;
    }

    public void setQuery(String q) {
        query = q == null ? "" : q;
    }

    @Override
    public int getItemViewType(int position) {
        return items.get(position).kind;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        Context c = parent.getContext();
        if (viewType == Item.HEADER) {
            TextView tv = new TextView(c);
            float d = c.getResources().getDisplayMetrics().density;
            tv.setPadding((int) (16 * d), (int) (14 * d), (int) (16 * d), (int) (4 * d));
            tv.setTextColor(ContextCompat.getColor(c, R.color.chat_text_dim));
            tv.setTextSize(14);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new HeaderVH(tv);
        }
        return new RowVH(LayoutInflater.from(c).inflate(R.layout.item_person, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final Item it = items.get(position);
        if (holder instanceof HeaderVH) {
            ((HeaderVH) holder).tv.setText(it.text);
            return;
        }
        RowVH h = (RowVH) holder;
        AvatarLoader.load(h.avatar, it.uid);
        String n = names.get(it.uid);
        h.tvName.setText(n == null ? "" : n);
        h.dot.setVisibility(View.GONE);
        h.badge.setVisibility(View.GONE);
        if (it.kind == Item.MESSAGE) {
            h.tvSub.setText(snippet(h.itemView.getContext(), it.text));
            h.tvSub.setTextColor(ContextCompat.getColor(h.itemView.getContext(), R.color.chat_text_sub));
            h.tvSub.setVisibility(View.VISIBLE);
        } else {
            h.tvSub.setVisibility(View.GONE);
        }
        h.itemView.setOnClickListener(v -> listener.onOpen(it.uid));
    }

    /** মেলা অংশ নীল ও মোটা করে, লম্বা হলে মেলা জায়গার আশেপাশের অংশ দেখায় */
    private CharSequence snippet(Context c, String text) {
        if (text == null) return "";
        String s = text.replace('\n', ' ');
        int idx = s.toLowerCase(Locale.ROOT).indexOf(query.toLowerCase(Locale.ROOT));
        int start = 0;
        if (idx > 25) {
            start = idx - 25;
            s = "\u2026" + s.substring(start);
            idx = idx - start + 1;
        }
        SpannableString sp = new SpannableString(s);
        if (idx >= 0 && !query.isEmpty() && idx + query.length() <= s.length()) {
            sp.setSpan(new ForegroundColorSpan(ContextCompat.getColor(c, R.color.chat_accent)),
                    idx, idx + query.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sp.setSpan(new StyleSpan(Typeface.BOLD), idx, idx + query.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sp;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class HeaderVH extends RecyclerView.ViewHolder {
        final TextView tv;

        HeaderVH(TextView v) {
            super(v);
            tv = v;
        }
    }

    static class RowVH extends RecyclerView.ViewHolder {
        final ImageView avatar;
        final View dot;
        final TextView badge, tvName, tvSub;

        RowVH(View v) {
            super(v);
            avatar = v.findViewById(R.id.avatar);
            dot = v.findViewById(R.id.dot);
            badge = v.findViewById(R.id.badge);
            tvName = v.findViewById(R.id.tvName);
            tvSub = v.findViewById(R.id.tvSub);
        }
    }
}
