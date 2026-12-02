package com.familychat.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Supabase profiles থেকে নাম ও ছবির চাবি পড়ে মনে রাখে। শুধু মেইন থ্রেড থেকে ব্যবহার করুন। */
public class ProfileCache {

    public static class Profile {
        public final String uid;
        public final String name;
        public final String avatarKey;

        Profile(String uid, String name, String avatarKey) {
            this.uid = uid;
            this.name = name;
            this.avatarKey = avatarKey;
        }

        /** ছবির পুরো লিংক, না পেলে null (তখন অক্ষর-অ্যাভাটার দেখানো হয়) */
        public String avatarUrl() {
            if (avatarKey == null || avatarKey.trim().isEmpty()) return null;
            String k = avatarKey.trim();
            if (k.startsWith("http://") || k.startsWith("https://")) return k;
            if (DbPaths.AVATAR_BASE_URL.isEmpty()) return null;
            return DbPaths.AVATAR_BASE_URL + k;
        }
    }

    public interface Callback {
        void onProfile(Profile p);
    }

    /** প্রোফাইল না পেলে/নাম খালি থাকলে এই নাম বসে */
    public static final String FALLBACK_NAME = "User";

    private static final Map<String, Profile> cache = new HashMap<>();
    private static final Map<String, List<Callback>> pending = new HashMap<>();

    /** অ্যাকাউন্ট বদলালে/লগইনের পর পুরনো (ভুল) ক্যাশ ফেলে দেয়। শুধু মেইন থ্রেডে */
    public static void clear() {
        cache.clear();
    }

    public static Profile peek(String uid) {
        return cache.get(uid);
    }

    /** অনেকজনের প্রোফাইল এক অনুরোধে এনে ক্যাশে রাখে (তালিকা দেখানোর আগে ডাকুন) */
    public static void prefetch(Collection<String> uids, final Runnable done) {
        final List<String> need = new ArrayList<>();
        for (String u : uids) if (!cache.containsKey(u)) need.add(u);
        if (need.isEmpty()) {
            done.run();
            return;
        }
        StringBuilder in = new StringBuilder();
        for (String u : need) {
            if (in.length() > 0) in.append(',');
            in.append(u);
        }
        Supa.get(DbPaths.PROFILES + "?id=in.(" + in + ")&select=id,name," + DbPaths.AVATAR_KEY_FIELD,
                (arr, err) -> {
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) put(arr.optJSONObject(i));
                    }
                    for (String u : need) {
                        // লগআউট অবস্থায় (টোকেন ছাড়া) খালি উত্তর আসে: তখন "User" ক্যাশ করলে পরে লগইনের পরও আটকে থাকত
                        if (!cache.containsKey(u) && Supa.loggedIn()) cache.put(u, new Profile(u, FALLBACK_NAME, null));
                    }
                    done.run();
                });
    }

    public static void get(final String uid, Callback cb) {
        Profile p = cache.get(uid);
        if (p != null) {
            cb.onProfile(p);
            return;
        }
        List<Callback> waiting = pending.get(uid);
        if (waiting != null) {
            waiting.add(cb);
            return;
        }
        waiting = new ArrayList<>();
        waiting.add(cb);
        pending.put(uid, waiting);

        Supa.get(DbPaths.PROFILES + "?id=eq." + uid + "&select=id,name," + DbPaths.AVATAR_KEY_FIELD,
                (arr, err) -> {
                    Profile pr = null;
                    if (arr != null && arr.length() > 0) pr = put(arr.optJSONObject(0));
                    if (pr == null) {
                        pr = new Profile(uid, FALLBACK_NAME, null);
                        // ত্রুটি হলে বা লগআউট অবস্থায় ক্যাশে না রেখে পরে আবার চেষ্টা হবে
                        if (err == null && Supa.loggedIn()) cache.put(uid, pr);
                    }
                    deliver(uid, pr);
                });
    }

    private static Profile put(JSONObject o) {
        if (o == null) return null;
        String id = o.optString("id", null);
        if (id == null) return null;
        String name = o.isNull("name") ? "" : o.optString("name", "");
        String key = o.isNull(DbPaths.AVATAR_KEY_FIELD) ? null : o.optString(DbPaths.AVATAR_KEY_FIELD, null);
        Profile p = new Profile(id, name.isEmpty() ? FALLBACK_NAME : name, key);
        cache.put(id, p);
        return p;
    }

    private static void deliver(String uid, Profile p) {
        List<Callback> list = pending.remove(uid);
        if (list == null) return;
        for (Callback c : list) c.onProfile(p);
    }
}
