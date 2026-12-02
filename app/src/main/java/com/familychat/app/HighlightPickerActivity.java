package com.familychat.app;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "Highlight Followers": ফলোয়ারদের তালিকা থেকে বাছাই করে OK দিলে
 * হোম স্ক্রিনের হাইলাইট সারিতে বসে। Discard/পিছনে গেলে কিছু বদলায় না।
 */
public class HighlightPickerActivity extends AppCompatActivity {

    /** হাইলাইট সারিতে সর্বোচ্চ কতজন রাখা যাবে */
    static final int MAX_HIGHLIGHTS = 10;

    private String me;
    private SharedPreferences prefs;

    private final List<String> all = new ArrayList<>();        // সব uid
    private final List<String> shown = new ArrayList<>();      // সার্চ ফিল্টারের পর
    private final Map<String, String> names = new HashMap<>();
    private final Set<String> selected = new LinkedHashSet<>();
    private final List<String> initialOrder = new ArrayList<>(); // আগের হাইলাইটের ক্রম

    private Adapter adapter;
    private TextView tvEmpty, tvCount;
    private String query = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        me = Supa.uid();
        if (me == null) {
            finish();
            return;
        }
        setContentView(R.layout.activity_highlight_picker);
        prefs = getSharedPreferences(HomeActivity.PREFS, MODE_PRIVATE);
        tvEmpty = findViewById(R.id.tvEmpty);
        tvCount = findViewById(R.id.tvCount);

        for (String id : prefs.getString(HomeActivity.highlightKey(me), "").split(",")) {
            if (!id.trim().isEmpty() && initialOrder.size() < MAX_HIGHLIGHTS) {
                initialOrder.add(id.trim());
                selected.add(id.trim());
            }
        }
        updateCount();

        RecyclerView rv = findViewById(R.id.rv);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new Adapter();
        rv.setAdapter(adapter);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnDiscard).setOnClickListener(v -> finish());
        findViewById(R.id.btnOk).setOnClickListener(v -> save());
        findViewById(R.id.btnGroup).setOnClickListener(v ->
                Toast.makeText(this, "Group chat is coming soon", Toast.LENGTH_SHORT).show());

        ((EditText) findViewById(R.id.etSearch)).addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                query = s.toString().trim().toLowerCase();
                applyFilter();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        loadFollowers();
    }

    /** ফলো করা ও ফলোয়ার — সবাই তালিকায় আসে */
    private void loadFollowers() {
        final Set<String> ids = new LinkedHashSet<>(initialOrder); // আগের হাইলাইটও থাকে, যাতে বাদ দেওয়া যায়
        final int[] pending = {2};
        final boolean[] failed = {false};
        for (final String[] q : new String[][]{
                {"follower_id=eq." + me, "followee_id"},     // আমি যাদের ফলো করি
                {"followee_id=eq." + me, "follower_id"}}) {  // যারা আমাকে ফলো করে
            Supa.get(DbPaths.FOLLOWS + "?" + q[0] + "&select=" + q[1], (arr, err) -> {
                if (err != null) failed[0] = true;
                else {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o != null && !o.isNull(q[1])) ids.add(o.optString(q[1]));
                    }
                }
                if (--pending[0] == 0) {
                    if (failed[0] && ids.isEmpty()) {
                        Toast.makeText(this, "Could not load list", Toast.LENGTH_LONG).show();
                    } else {
                        resolveNames(ids);
                    }
                }
            });
        }
    }

    private void resolveNames(Set<String> ids) {
        ids.remove(me);
        if (ids.isEmpty()) {
            tvEmpty.setVisibility(View.VISIBLE);
            return;
        }
        final List<String> order = new ArrayList<>(ids);
        ProfileCache.prefetch(order, () -> {
            for (String uid : order) {
                ProfileCache.Profile p = ProfileCache.peek(uid);
                names.put(uid, p == null ? "User" : p.name);
            }
            all.addAll(order);
            applyFilter();
        });
    }

    private void applyFilter() {
        shown.clear();
        for (String uid : all) {
            String n = names.get(uid);
            if (query.isEmpty() || (n != null && n.toLowerCase().contains(query))) shown.add(uid);
        }
        adapter.notifyDataSetChanged();
        tvEmpty.setText(all.isEmpty() ? "No followers yet" : "No match found");
        tvEmpty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void updateCount() {
        tvCount.setText(selected.size() + "/" + MAX_HIGHLIGHTS);
    }

    private void save() {
        List<String> result = new ArrayList<>();
        for (String id : initialOrder) { // আগে যারা ছিল তাদের ক্রম ঠিক থাকে
            if (selected.contains(id)) result.add(id);
        }
        for (String id : all) {
            if (selected.contains(id) && !result.contains(id)) result.add(id);
        }
        StringBuilder sb = new StringBuilder();
        for (String id : result.subList(0, Math.min(result.size(), MAX_HIGHLIGHTS))) {
            if (sb.length() > 0) sb.append(',');
            sb.append(id);
        }
        prefs.edit().putString(HomeActivity.highlightKey(me), sb.toString()).apply();
        finish();
    }

    private class Adapter extends RecyclerView.Adapter<Adapter.VH> {

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_pick_follower, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            final String uid = shown.get(position);
            AvatarLoader.load(h.avatar, uid);
            h.tvName.setText(names.get(uid));
            h.cb.setChecked(selected.contains(uid));
            h.itemView.setOnClickListener(v -> {
                if (!selected.remove(uid)) {
                    if (selected.size() >= MAX_HIGHLIGHTS) {
                        Toast.makeText(HighlightPickerActivity.this,
                                "You can highlight up to " + MAX_HIGHLIGHTS + " people",
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    selected.add(uid);
                }
                updateCount();
                int pos = h.getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos);
            });
        }

        @Override
        public int getItemCount() {
            return shown.size();
        }

        class VH extends RecyclerView.ViewHolder {
            ImageView avatar;
            TextView tvName;
            CheckBox cb;

            VH(View v) {
                super(v);
                avatar = v.findViewById(R.id.avatar);
                tvName = v.findViewById(R.id.tvName);
                cb = v.findViewById(R.id.cb);
            }
        }
    }
}
