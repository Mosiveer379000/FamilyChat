package com.familychat.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * হোম স্ক্রিন:
 *  - উপরে এডিট বাটন -> কাদের হাইলাইট সারিতে রাখবেন বাছাই
 *  - হাইলাইট সারি: হিস্টোরি থাকলে নীল রিং + চাপলে হিস্টোরি ভিউয়ার, না থাকলে সাধারণ + চাপলে প্রোফাইল
 *  - নিচে সাম্প্রতিক কথোপকথন (userchats/{me}); এক পেজের কম হলে নিচে "No more conversation"
 *  - নিচের মেনু: Chats (আসল), People / Notifications / Menu (এখন ডেমো)
 *  - এই স্ক্রিন সামনে থাকলে Family Book-এর মেসেঞ্জার আইকনের লাল ডট (না-পড়া সংখ্যা) ০ হয়ে যায়
 */
public class HomeActivity extends AppCompatActivity {

    static final String PREFS = "family_chat_home";

    /** হাইলাইট করা মানুষের তালিকা (কমা দিয়ে uid) যে চাবিতে রাখা হয় */
    static String highlightKey(String uid) {
        return "hl_" + uid;
    }

    private String me;
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private SharedPreferences prefs;

    private final List<Conversation> convs = new ArrayList<>();
    private final List<String> highlights = new ArrayList<>();

    private ConversationAdapter convAdapter;
    private StoryRowAdapter storyAdapter;
    private RecyclerView rvStories, rvChats;
    private View homeContent, homeHeader, peopleContent, tvPeopleEmpty;
    private TextView tvDemo, tvActive;
    private RecyclerView rvPeople;
    private PeopleAdapter peopleAdapter;
    private final List<String> people = new ArrayList<>();   // সব বন্ধু
    private final List<String> shown = new ArrayList<>();    // বর্তমান ট্যাবে যা দেখানো হয় (Active / Friends)
    private EditText etSearch;
    private RecyclerView rvSearch;
    private View tvSearchEmpty;
    private SearchAdapter searchAdapter;
    private final List<SearchAdapter.Item> searchItems = new ArrayList<>();
    private final Runnable[] searchTask = new Runnable[1];
    private boolean activeTabSelected = false;                // false = Friends ট্যাব
    private View tabActive;
    private TextView tabFriends;
    private final Map<String, String> peopleNames = new HashMap<>();
    private final Map<String, Boolean> onlineMap = new HashMap<>();
    private final Map<String, Long> lastActiveMap = new HashMap<>();
    private boolean peopleVisible = false;
    private View[] tabs;

    private static final long PRESENCE_POLL_MS = 15000;
    private final Runnable convRefresh = this::refreshConversations;
    private final Runnable presencePoll = new Runnable() {
        @Override
        public void run() {
            pollPresence();
            handler.postDelayed(this, PRESENCE_POLL_MS);
        }
    };
    private boolean resumedOnce = false;

    /** এই স্ক্রিন এখন সামনে আছে কি (সামনে থাকলে নতুন মেসেজ দেখাই যাচ্ছে, তাই লাল ডটে গোনা হয় না) */
    private boolean foreground = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        me = Supa.uid();
        if (me == null) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }

        setContentView(R.layout.activity_home);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        homeContent = findViewById(R.id.homeContent);
        homeHeader = findViewById(R.id.homeHeader);
        peopleContent = findViewById(R.id.peopleContent);
        tvPeopleEmpty = findViewById(R.id.tvPeopleEmpty);
        tvActive = findViewById(R.id.tvActive);
        rvPeople = findViewById(R.id.rvPeople);
        tvDemo = findViewById(R.id.tvDemo);
        rvStories = findViewById(R.id.rvStories);
        rvChats = findViewById(R.id.rvChats);

        // হাইলাইট সারি
        rvStories.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        // হাইলাইটের কাউকে চাপলে সরাসরি চ্যাট খোলে (মেসেজ, ছবি, ভয়েস)
        storyAdapter = new StoryRowAdapter(highlights, (uid, hasStory) -> openChat(uid));
        rvStories.setAdapter(storyAdapter);

        // কথোপকথন তালিকা
        rvChats.setLayoutManager(new LinearLayoutManager(this));
        convAdapter = new ConversationAdapter(convs, me, new ConversationAdapter.Listener() {
            @Override
            public void onChat(String uid) {
                openChat(uid);
            }

            @Override
            public void onStory(String uid) {
                openStory(uid);
            }
        });
        rvChats.setAdapter(convAdapter);
        rvChats.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot) rvChats.post(this::updateFooter);
        });

        // People ট্যাব
        rvPeople.setLayoutManager(new LinearLayoutManager(this));
        peopleAdapter = new PeopleAdapter(shown, peopleNames, onlineMap, lastActiveMap, this::openChat);
        rvPeople.setAdapter(peopleAdapter);
        tabActive = findViewById(R.id.tabActive);
        tabFriends = findViewById(R.id.tabFriends);
        tabActive.setOnClickListener(v -> selectPeopleTab(true));
        tabFriends.setOnClickListener(v -> selectPeopleTab(false));
        styleCurrentPeopleTab();

        findViewById(R.id.btnEdit).setOnClickListener(v ->
                startActivity(new Intent(this, HighlightPickerActivity.class)));
        setupSearch();

        setupTabs();
        loadHighlights();
        FamilyChatApp.setOnline(true);
        ChatStore.addListener(convRefresh);
        refreshConversations();
        Inbox.pollNow();
        askStoragePermissionIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (me == null) return;
        foreground = true;
        clearBadge();   // Chat খুললেই Family Book-এর মেসেঞ্জার আইকনের লাল ডট চলে যাবে
        // ফিরে এলে হিস্টোরির নীল রিং নতুন করে যাচাই হবে
        if (resumedOnce) {
            StoryCache.clear();
            loadHighlights(); // হাইলাইট বাছাই স্ক্রিন থেকে ফিরলে সারি নতুন করে সাজে
            convAdapter.notifyDataSetChanged();
        }
        refreshConversations();
        Inbox.pollNow();
        resumedOnce = true;
    }

    @Override
    protected void onPause() {
        super.onPause();
        foreground = false;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ChatStore.removeListener(convRefresh);
        handler.removeCallbacks(presencePoll);
    }

    /** না-পড়া সংখ্যা ০ (Family Book-এর লাল ডট মুছে যায়) */
    private void clearBadge() {
        String uid = Supa.uid();
        if (uid != null) BadgeStore.set(this, uid, 0);
    }

    // ==================== কথোপকথন ====================
    /** ফোনের ডেটাবেস থেকে (WhatsApp-এর মতো); নতুন মেসেজ এলে নিজে থেকেই নতুন হয় */
    private void refreshConversations() {
        convs.clear();
        for (Conversation cv : ChatStore.of(this).conversations()) {
            if (!me.equals(cv.uid)) convs.add(cv);
        }
        convAdapter.notifyDataSetChanged();
        rvChats.post(this::updateFooter);
        // Home সামনে থাকা অবস্থায় নতুন মেসেজ এলে সেটা দেখাই যাচ্ছে -> ডটে গোনা হবে না
        if (foreground) clearBadge();
    }

    /** Android ৯ ও আগের ফোনে ফাইল ম্যানেজারে সেভ করতে অনুমতি লাগে */
    private void askStoragePermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT < 29
                && ContextCompat.checkSelfPermission(this, android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            androidx.core.app.ActivityCompat.requestPermissions(this,
                    new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 301);
        }
    }

    /**
     * তালিকার সারিগুলো মিলে পর্দা ভরলে (এক পেজ বা বেশি): footer 0 — লেখা ও লাইন থাকে না।
     * না ভরলে: বাকি খালি জায়গাটাই footer, সেখানে "No more conversation" বসে।
     */
    private void updateFooter() {
        int h = rvChats.getHeight();
        if (h <= 0) return; // লেআউট হলে listener আবার ডাকবে
        int rowH = getResources().getDimensionPixelSize(R.dimen.conversation_row_height);
        int min = getResources().getDimensionPixelSize(R.dimen.conversation_footer_min);
        int free = h - convs.size() * rowH;
        convAdapter.setFooterHeight(free >= min ? free : 0);
    }

    // ==================== হাইলাইট ====================
    private void loadHighlights() {
        highlights.clear();
        String saved = prefs.getString(highlightKey(me), "");
        for (String id : saved.split(",")) {
            if (!id.trim().isEmpty()) highlights.add(id.trim());
        }
        storyAdapter.notifyDataSetChanged();
        rvStories.setVisibility(highlights.isEmpty() ? View.GONE : View.VISIBLE);
    }

    // ==================== খোলা ====================
    private void openChat(final String uid) {
        ProfileCache.get(uid, p -> {
            Intent i = new Intent(this, ChatActivity.class);
            i.putExtra("uid", uid);
            i.putExtra("name", p.name);
            startActivity(i);
        });
    }

    /** পরে আসল হিস্টোরি ভিউয়ার বসবে (যেটা সবচেয়ে সাম্প্রতিক হিস্টোরি সেটা আগে চলবে) */
    private void openStory(final String uid) {
        ProfileCache.get(uid, p -> openPlaceholder(p.name + " – history", "History viewer (demo)"));
    }

    /** চ্যাটের প্রোফাইল (Family Book-এর নয়) — এখন ডেমো */
    private void openProfile(final String uid) {
        ProfileCache.get(uid, p -> openPlaceholder(p.name, "Chat profile (demo)"));
    }

    private void openPlaceholder(String title, String sub) {
        Intent i = new Intent(this, PlaceholderActivity.class);
        i.putExtra("title", title);
        i.putExtra("sub", sub);
        startActivity(i);
    }

    // ==================== People ট্যাব ====================
    /** ফলো করা + ফলোয়ার সবাইকে ছবি সহ দেখায় (follows টেবিল); অনলাইন অবস্থা ১৫ সেকেন্ডে নতুন হয় */
    private void loadPeople() {
        final Set<String> ids = new LinkedHashSet<>();
        final int[] pending = {2};
        Supa.get(DbPaths.FOLLOWS + "?follower_id=eq." + me + "&select=followee_id", (arr, err) -> {
            collect(arr, "followee_id", ids);
            if (--pending[0] == 0) resolvePeople(ids);
        });
        Supa.get(DbPaths.FOLLOWS + "?followee_id=eq." + me + "&select=follower_id", (arr, err) -> {
            collect(arr, "follower_id", ids);
            if (--pending[0] == 0) resolvePeople(ids);
        });
    }

    private static void collect(JSONArray arr, String key, Set<String> out) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && !o.isNull(key)) out.add(o.optString(key));
        }
    }

    private void resolvePeople(Set<String> ids) {
        ids.remove(me);
        final List<String> order = new ArrayList<>(ids);
        if (order.isEmpty()) {
            people.clear();
            applyPeopleFilter();
            updateActive();
            return;
        }
        ProfileCache.prefetch(order, () -> {
            for (String uid : order) {
                ProfileCache.Profile p = ProfileCache.peek(uid);
                peopleNames.put(uid, p == null ? "User" : p.name);
            }
            Collections.sort(order, (a, b) -> {
                String na = peopleNames.get(a), nb = peopleNames.get(b);
                return (na == null ? "" : na).compareToIgnoreCase(nb == null ? "" : nb);
            });
            people.clear();
            people.addAll(order);
            applyPeopleFilter();
            handler.removeCallbacks(presencePoll);
            if (peopleVisible) handler.post(presencePoll);
        });
    }

    /** সবার presence এক অনুরোধে আনে */
    private void pollPresence() {
        if (people.isEmpty()) return;
        StringBuilder in = new StringBuilder();
        for (String uid : people) {
            if (in.length() > 0) in.append(',');
            in.append(uid);
        }
        Supa.get(DbPaths.PRESENCE + "?user_id=in.(" + in + ")&select=user_id,is_online,updated_at", (arr, err) -> {
            if (arr == null) return;
            long now = System.currentTimeMillis();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String uid = o.optString("user_id");
                long t = Supa.parseTime(o.isNull("updated_at") ? null : o.optString("updated_at"));
                boolean online = o.optBoolean("is_online", false) && now - t < DbPaths.ONLINE_WINDOW_MS;
                onlineMap.put(uid, online);
                if (t > 0) lastActiveMap.put(uid, t);
            }
            applyPeopleFilter();
            updateActive();
        });
    }

    // ==================== সার্চ: ইউজারের নাম + মেসেজের লেখা ====================
    private void setupSearch() {
        etSearch = findViewById(R.id.etSearch);
        rvSearch = findViewById(R.id.rvSearch);
        tvSearchEmpty = findViewById(R.id.tvSearchEmpty);
        rvSearch.setLayoutManager(new LinearLayoutManager(this));
        searchAdapter = new SearchAdapter(searchItems, peopleNames, uid -> {
            hideKeyboard();
            openChat(uid);
        });
        rvSearch.setAdapter(searchAdapter);
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                if (searchTask[0] != null) handler.removeCallbacks(searchTask[0]);
                final String q = cleanQuery(e.toString());
                if (q.isEmpty()) {
                    rvSearch.setVisibility(View.GONE);
                    tvSearchEmpty.setVisibility(View.GONE);
                    return;
                }
                searchTask[0] = () -> runSearch(q);
                handler.postDelayed(searchTask[0], 300);
            }
        });
        etSearch.setOnEditorActionListener((v, actionId, ev) -> {
            hideKeyboard();
            return true;
        });
    }

    private static String cleanQuery(String s) {
        return s.replace("*", "").replace(",", " ").trim();
    }

    private void runSearch(final String q) {
        // মেসেজ: ফোনের ডেটাবেস থেকে (সঙ্গে সঙ্গে)
        final List<String[]> msgHits = ChatStore.of(this).searchText(q, 30);
        // মানুষ: নাম মিললে সার্ভারের profiles থেকে
        Supa.get(DbPaths.PROFILES + "?name=ilike.*" + Uri.encode(q) + "*&id=neq." + me
                + "&select=id&limit=20", (arr, err) -> {
            if (!q.equals(cleanQuery(etSearch.getText().toString()))) return; // লেখা বদলে গেছে
            final List<String> peopleIds = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o != null && !o.isNull("id")) peopleIds.add(o.optString("id"));
                }
            }
            final Set<String> need = new LinkedHashSet<>(peopleIds);
            for (String[] h : msgHits) need.add(h[0]);
            ProfileCache.prefetch(need, () -> {
                for (String uid : need) {
                    ProfileCache.Profile p = ProfileCache.peek(uid);
                    peopleNames.put(uid, p == null ? "User" : p.name);
                }
                searchItems.clear();
                if (!peopleIds.isEmpty()) {
                    searchItems.add(SearchAdapter.Item.header("People"));
                    for (String uid : peopleIds) searchItems.add(SearchAdapter.Item.person(uid));
                }
                if (!msgHits.isEmpty()) {
                    searchItems.add(SearchAdapter.Item.header("Messages"));
                    for (String[] h : msgHits) searchItems.add(SearchAdapter.Item.message(h[0], h[1]));
                }
                searchAdapter.setQuery(q);
                searchAdapter.notifyDataSetChanged();
                boolean empty = searchItems.isEmpty();
                rvSearch.setVisibility(empty ? View.GONE : View.VISIBLE);
                tvSearchEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
            });
        });
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && etSearch != null) imm.hideSoftInputFromWindow(etSearch.getWindowToken(), 0);
        if (etSearch != null) etSearch.clearFocus();
    }

    // ==================== Active / Friends ট্যাব ====================
    private void selectPeopleTab(boolean active) {
        activeTabSelected = active;
        styleCurrentPeopleTab();
        applyPeopleFilter();
    }

    /** নির্বাচিত ট্যাব: নীল লেখা + নীল রেখার বক্স। অন্যটা সাধারণ। */
    private void styleCurrentPeopleTab() {
        int blue = ContextCompat.getColor(this, R.color.chat_accent);
        int white = ContextCompat.getColor(this, R.color.chat_text);
        tabActive.setBackgroundResource(activeTabSelected ? R.drawable.bg_tab_on : R.drawable.bg_tab_off);
        tvActive.setTextColor(white);   // "0 active" লেখা সবসময় সাদা
        tabFriends.setBackgroundResource(activeTabSelected ? R.drawable.bg_tab_off : R.drawable.bg_tab_on);
        tabFriends.setTextColor(activeTabSelected ? white : blue);
    }

    /** Active ট্যাবে শুধু অনলাইন, Friends ট্যাবে সবাই */
    private void applyPeopleFilter() {
        shown.clear();
        for (String uid : people) {
            if (!activeTabSelected || Boolean.TRUE.equals(onlineMap.get(uid))) shown.add(uid);
        }
        peopleAdapter.notifyDataSetChanged();
        boolean empty = shown.isEmpty();
        tvPeopleEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) ((TextView) tvPeopleEmpty).setText(activeTabSelected ? "No one is active right now" : "No friends yet");
    }

    private void updateActive() {
        int n = 0;
        for (Boolean b : onlineMap.values()) if (Boolean.TRUE.equals(b)) n++;
        tvActive.setText(n + " active");
    }

    // ==================== নিচের মেনু ====================
    private void setupTabs() {
        tabs = new View[]{
                findViewById(R.id.navChats), findViewById(R.id.navPeople),
                findViewById(R.id.navNotifications), findViewById(R.id.navMenu)
        };
        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            tabs[i].setOnClickListener(v -> {
                if (idx == 3) { // Menu: প্রোফাইল, Settings, Log out
                    startActivity(new Intent(this, MenuActivity.class));
                } else {
                    selectTab(idx);
                }
            });
        }
        selectTab(0);
    }

    private void selectTab(int index) {
        if (index != 0 && etSearch != null) {
            etSearch.setText("");
            hideKeyboard();
        }
        int on = ContextCompat.getColor(this, R.color.chat_accent);
        int off = ContextCompat.getColor(this, R.color.chat_nav_off);
        for (int i = 0; i < tabs.length; i++) {
            ViewGroup g = (ViewGroup) tabs[i];
            int c = i == index ? on : off;
            ((ImageView) g.getChildAt(0)).setColorFilter(c);
            ((TextView) g.getChildAt(1)).setTextColor(c);
        }
        homeHeader.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        homeContent.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        peopleContent.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        tvDemo.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        if (index == 2) tvDemo.setText("Notifications (demo)");
        peopleVisible = index == 1;
        handler.removeCallbacks(presencePoll);
        if (index == 1) loadPeople();
    }
}
