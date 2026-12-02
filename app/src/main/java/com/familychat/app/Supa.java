package com.familychat.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Supabase-এর হালকা ক্লায়েন্ট (কোনো বাড়তি লাইব্রেরি লাগে না): লগইন (Auth) + REST (PostgREST)।
 * সব কল ব্যাকগ্রাউন্ডে চলে, ফলাফল মেইন থ্রেডে আসে।
 */
public final class Supa {

    /** Family Book-এর একই Supabase প্রজেক্ট (SupabaseRest.BASE / KEY এর সাথে মেলানো) */
    public static final String URL = "https://fnrixuetjyhsacukahna.supabase.co";
    public static final String ANON_KEY = "sb_publishable_P7lNqs7iNFe_GzxBxaqwDg_qxVl4mXb";

    public interface Callback<T> {
        /** সফল হলে error == null */
        void onResult(T value, String error);
    }

    private static final ExecutorService IO = Executors.newFixedThreadPool(4);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();
    /** অ্যাকাউন্ট-তালিকা পড়া→বদলানো→লেখা একসাথে (থ্রেড-সেফ)। নেটওয়ার্ক-লকের (LOCK) থেকে আলাদা, তাই মেইন থ্রেড আটকায় না */
    private static final Object ACC_LOCK = new Object();

    private static SharedPreferences sp, accSp;
    private static Context appCtx;
    private static String accessToken, refreshToken, userId;
    private static long expiresAtMs;

    private Supa() {
    }

    public static void init(Context c) {
        appCtx = c.getApplicationContext();
        sp = c.getApplicationContext().getSharedPreferences("supa_session", Context.MODE_PRIVATE);
        accSp = c.getApplicationContext().getSharedPreferences("supa_accounts", Context.MODE_PRIVATE);
        accessToken = sp.getString("at", null);
        refreshToken = sp.getString("rt", null);
        userId = sp.getString("uid", null);
        expiresAtMs = sp.getLong("exp", 0);
        // অ্যাপ খুললে (লগইন থাকলে) প্রতিবার একবার নাম/ইউজারনেম ফোনে সেভ করে রাখে,
        // যাতে লগআউটের পর Continue স্ক্রিনে সবসময় নাম পাওয়া যায় (আগের সেশনের অ্যাকাউন্টেও)
        if (loggedIn() && !metaRefreshed) {
            metaRefreshed = true;
            ensureMeta(null);
        }
    }

    private static boolean metaRefreshed = false;

    // ==================== সেশন ====================
    public static String uid() {
        return userId;
    }

    public static boolean loggedIn() {
        return userId != null && refreshToken != null;
    }

    /**
     * লগআউট (Messenger-এর মতো): সেশন মোছে, কিন্তু অ্যাকাউন্টটা এই ফোনে মনে রাখে —
     * পরের বার "Continue" স্ক্রিনে এক ট্যাপে ঢোকা যায়। পুরো মুছতে signOutAndForget() ব্যবহার করুন।
     */
    public static void signOut() {
        synchronized (LOCK) {
            if (userId != null && accSp != null) {
                accSp.edit().putString("last_uid", userId).apply();
            }
            accessToken = refreshToken = userId = null;
            expiresAtMs = 0;
            if (sp != null) sp.edit().clear().apply();
            BadgeStore.clear(appCtx);   // লগআউটে Family Book-এ ডট থাকবে না
        }
    }

    /** "Remove account": সেশন মোছে এবং ফোনের অ্যাকাউন্ট-তালিকা থেকেও সরায় (আর এক ট্যাপে ঢোকা যাবে না) */
    public static void signOutAndForget() {
        synchronized (LOCK) {
            if (userId != null) removeAccount(userId);
            accessToken = refreshToken = userId = null;
            expiresAtMs = 0;
            if (sp != null) sp.edit().clear().apply();
            BadgeStore.clear(appCtx);
        }
    }

    // ==================== এই ফোনের একাধিক অ্যাকাউন্ট (সর্বোচ্চ ৫) ====================
    public static class Acct {
        public String uid = "", name = "", username = "", rt = "", email = "", pw = "";
    }

    public static List<Acct> accounts() {
        List<Acct> out = new ArrayList<>();
        if (accSp == null) return out;
        try {
            JSONArray a = new JSONArray(accSp.getString("list", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Acct x = new Acct();
                x.uid = o.optString("uid");
                x.name = o.optString("name");
                x.username = o.optString("username");
                x.rt = o.optString("rt");
                x.email = o.optString("email");
                x.pw = o.optString("pw");
                out.add(x);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void writeAccounts(List<Acct> l) {
        if (accSp == null) return;
        try {
            JSONArray a = new JSONArray();
            for (Acct x : l) {
                a.put(new JSONObject().put("uid", x.uid).put("name", x.name)
                        .put("username", x.username).put("rt", x.rt)
                        .put("email", x.email).put("pw", x.pw));
            }
            accSp.edit().putString("list", a.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static void touchAccount(String uid, String rt) {
        synchronized (ACC_LOCK) {
            List<Acct> l = accounts();
            Acct found = null;
            for (Acct x : l) if (x.uid.equals(uid)) found = x;
            if (found == null) {
                found = new Acct();
                found.uid = uid;
            } else {
                l.remove(found);   // শেষে সরিয়ে নেবো: তালিকার শেষটাই সবচেয়ে সদ্য ব্যবহৃত
            }
            l.add(found);
            while (l.size() > 5) l.remove(0);   // ৫টার বেশি হলে সবচেয়ে কম ব্যবহৃত বাদ
            found.rt = rt;
            writeAccounts(l);
        }
    }

    public static void setAccountMeta(String uid, String name, String username) {
        synchronized (ACC_LOCK) {
            List<Acct> l = accounts();
            for (Acct x : l) {
                if (x.uid.equals(uid)) {
                    if (name != null) x.name = name;
                    if (username != null) x.username = username;
                }
            }
            writeAccounts(l);
        }
    }

    /** পারিবারিক অ্যাপ: ইমেইল ও পাসওয়ার্ড ফোনে সেভ (টোকেন বাতিল হলেও Continue কাজ করার জন্য) */
    public static void saveCredentials(String uid, String email, String pw) {
        if (uid == null || email == null || pw == null || email.isEmpty() || pw.isEmpty()) return;
        synchronized (ACC_LOCK) {
            List<Acct> l = accounts();
            boolean changed = false;
            for (Acct x : l) {
                if (x.uid.equals(uid)) {
                    x.email = email;
                    x.pw = pw;
                    changed = true;
                }
            }
            if (changed) writeAccounts(l);
        }
    }

    public static void removeAccount(String uid) {
        synchronized (ACC_LOCK) {
            List<Acct> l = accounts();
            for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).uid.equals(uid)) l.remove(i);
            writeAccounts(l);
        }
        AccountPhotos.delete(appCtx, uid);
    }

    public static Acct currentAccount() {
        for (Acct x : accounts()) if (x.uid.equals(userId)) return x;
        return null;
    }

    /** এই ফোনে মনে রাখা (এক ট্যাপে ঢোকার মতো) অ্যাকাউন্ট আছে কি */
    public static boolean hasAccount(String uid) {
        if (uid == null) return false;
        for (Acct x : accounts()) if (x.uid.equals(uid) && (!x.rt.isEmpty() || !x.pw.isEmpty())) return true;
        return false;
    }

    /** সবশেষ যে অ্যাকাউন্ট থেকে লগআউট/ব্যবহার হয়েছে (না থাকলে তালিকার শেষেরটা); কিছু না থাকলে null */
    public static Acct lastAccount() {
        String last = accSp == null ? null : accSp.getString("last_uid", null);
        Acct fallback = null;
        for (Acct x : accounts()) {
            if (x.rt.isEmpty() && x.pw.isEmpty()) continue;
            if (x.uid.equals(last)) return x;
            fallback = x;
        }
        return fallback;
    }

    /** ফোনে সেভ করা অ্যাকাউন্টে ঢোকা: আগে টোকেন, না চললে সেভ করা ইমেইল-পাসওয়ার্ড দিয়ে */
    public static void switchTo(String uid, final Callback<String> cb) {
        for (final Acct x : accounts()) {
            if (!x.uid.equals(uid)) continue;
            final boolean hasPw = !x.email.isEmpty() && !x.pw.isEmpty();
            if (!x.rt.isEmpty()) {
                signInWithRefresh(x.rt, (id, err) -> {
                    if (err == null || !hasPw) cb.onResult(id, err);
                    else signIn(x.email, x.pw, cb);
                });
            } else if (hasPw) {
                signIn(x.email, x.pw, cb);
            } else {
                cb.onResult(null, "Account not found, please log in again");
            }
            return;
        }
        cb.onResult(null, "Account not found, please log in again");
    }

    /** Family Book-এর দেওয়া একবার-ব্যবহারযোগ্য কোড দিয়ে আলাদা নতুন সেশন বানায় */
    public static void verifyHandoff(final String tokenHash, final Callback<String> cb) {
        IO.execute(() -> {
            try {
                JSONObject body = new JSONObject().put("type", "magiclink").put("token_hash", tokenHash);
                String res = http("POST", "/auth/v1/verify", body.toString(), null, false);
                saveSession(new JSONObject(res));
                deliver(cb, userId, null);
            } catch (Exception e) {
                deliver(cb, null, e.getMessage());
            }
        });
    }

    public static void signInWithRefresh(final String rt, final Callback<String> cb) {
        IO.execute(() -> {
            try {
                JSONObject body = new JSONObject().put("refresh_token", rt);
                String res = http("POST", "/auth/v1/token?grant_type=refresh_token", body.toString(), null, false);
                saveSession(new JSONObject(res));
                deliver(cb, userId, null);
            } catch (Exception e) {
                deliver(cb, null, e.getMessage());
            }
        });
    }

    /** বর্তমান অ্যাকাউন্টের নাম ও ইউজারনেম ফোনে মনে রাখে (Switch profile তালিকার জন্য) */
    public static void ensureMeta(final Runnable done) {
        final String uid = userId;
        if (uid == null) return;
        get("profiles?id=eq." + uid + "&select=name,username," + DbPaths.AVATAR_KEY_FIELD, (arr, err) -> {
            if (arr != null && arr.length() > 0) {
                JSONObject o = arr.optJSONObject(0);
                if (o != null) {
                    String nm = o.isNull("name") ? "" : o.optString("name");
                    String un = o.isNull("username") ? "" : o.optString("username");
                    // খালি মান এলে ফোনে রাখা আগের নাম/ইউজারনেম মুছবো না
                    setAccountMeta(uid, nm.isEmpty() ? null : nm, un.isEmpty() ? null : un);
                    // ছবি বড় মাপে ফোনে রাখে, যাতে লগআউটের পর Continue স্ক্রিনে ছবি আসে
                    String key = o.isNull(DbPaths.AVATAR_KEY_FIELD) ? "" : o.optString(DbPaths.AVATAR_KEY_FIELD, "").trim();
                    if (key.isEmpty()) AccountPhotos.delete(appCtx, uid);
                    else AvatarLoader.cacheForAccount(appCtx, uid, key);
                }
            }
            if (done != null) done.run();
        });
    }

    public static void signIn(final String email, final String password, final Callback<String> cb) {
        IO.execute(() -> {
            try {
                JSONObject body = new JSONObject().put("email", email).put("password", password);
                String res = http("POST", "/auth/v1/token?grant_type=password", body.toString(), null, false);
                saveSession(new JSONObject(res));
                saveCredentials(userId, email, password);
                deliver(cb, userId, null);
            } catch (Exception e) {
                deliver(cb, null, e.getMessage());
            }
        });
    }

    private static void saveSession(JSONObject j) throws Exception {
        synchronized (LOCK) {
            accessToken = j.getString("access_token");
            refreshToken = j.getString("refresh_token");
            expiresAtMs = System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000L;
            String prevUid = userId;
            JSONObject u = j.optJSONObject("user");
            if (u != null) userId = u.getString("id");
            // অন্য অ্যাকাউন্টে ঢুকলে প্রোফাইল ক্যাশের পুরনো (ভুল "User") মান ফেলে দেয়
            if (userId != null && !userId.equals(prevUid)) {
                MAIN.post(ProfileCache::clear);
                BadgeStore.set(appCtx, userId, 0);   // অন্য অ্যাকাউন্টে ঢুকলে আগের অ্যাকাউন্টের সংখ্যা নয়
            }
            if (userId != null) {
                touchAccount(userId, refreshToken);
                if (accSp != null) accSp.edit().putString("last_uid", userId).apply();
                if (u != null) seedNameFromAuth(u);
            }
            if (sp != null) {
                sp.edit().putString("at", accessToken).putString("rt", refreshToken)
                        .putString("uid", userId).putLong("exp", expiresAtMs).apply();
            }
        }
    }

    /**
     * লগইনের উত্তরে থাকা user_metadata (name/full_name) বা ইমেইলের প্রথম অংশ দিয়ে নাম আগে বসায়,
     * যাতে প্রোফাইল আসার আগেও "User" না দেখায়। শুধু নাম খালি থাকলেই বসে; পরে profiles টেবিলের নাম সেটা বদলে দেয়।
     */
    private static void seedNameFromAuth(JSONObject u) {
        try {
            String id = u.optString("id", "");
            String nm = "";
            JSONObject md = u.optJSONObject("user_metadata");
            if (md != null) {
                for (String k : new String[]{"name", "full_name", "display_name"}) {
                    String v = md.optString(k, "");
                    if (!v.isEmpty()) {
                        nm = v;
                        break;
                    }
                }
            }
            if (nm.isEmpty()) {
                String email = u.optString("email", "");
                int at = email.indexOf('@');
                if (at > 0) nm = email.substring(0, at);
            }
            if (nm.isEmpty()) return;
            synchronized (ACC_LOCK) {
                List<Acct> l = accounts();
                boolean changed = false;
                for (Acct x : l) {
                    if (x.uid.equals(id) && x.name.isEmpty()) {
                        x.name = nm;
                        changed = true;
                    }
                }
                if (changed) writeAccounts(l);
            }
        } catch (Exception ignored) {
        }
    }

    /** পর্দায় দেখানোর নাম: name, না থাকলে username, তাও না থাকলে সাধারণ লেখা */
    public static String displayName(Acct a) {
        if (a == null) return "";
        if (a.name != null && !a.name.isEmpty()) return a.name;
        if (a.username != null && !a.username.isEmpty()) return a.username;
        return "Family Chat account";
    }

    /** টোকেনের মেয়াদ প্রায় শেষ হলে নতুন করে নেয় (ব্যাকগ্রাউন্ড থ্রেডে) */
    private static void ensureFresh() throws IOException {
        synchronized (LOCK) {
            if (refreshToken == null || System.currentTimeMillis() < expiresAtMs - 60_000) return;
            try {
                JSONObject body = new JSONObject().put("refresh_token", refreshToken);
                String res = http("POST", "/auth/v1/token?grant_type=refresh_token", body.toString(), null, false);
                saveSession(new JSONObject(res));
            } catch (Exception e) {
                throw new IOException("Session could not be renewed: " + e.getMessage());
            }
        }
    }

    // ==================== REST ====================
    /** GET /rest/v1/{path} — যেমন "follows?follower_id=eq.X&select=followee_id" */
    public static void get(final String path, final Callback<JSONArray> cb) {
        rest("GET", "/rest/v1/" + path, null, null, cb);
    }

    public static void insert(String table, JSONObject row, Callback<JSONArray> cb) {
        rest("POST", "/rest/v1/" + table, row.toString(), "return=minimal", cb);
    }

    public static void upsert(String table, String onConflict, JSONObject row, Callback<JSONArray> cb) {
        rest("POST", "/rest/v1/" + table + "?on_conflict=" + onConflict, row.toString(),
                "resolution=merge-duplicates,return=minimal", cb);
    }

    public static void rpc(String fn, JSONObject args, Callback<JSONArray> cb) {
        rest("POST", "/rest/v1/rpc/" + fn, (args == null ? new JSONObject() : args).toString(), null, cb);
    }

    private static void rest(final String method, final String path, final String body,
                             final String prefer, final Callback<JSONArray> cb) {
        IO.execute(() -> {
            try {
                ensureFresh();
                String res = http(method, path, body, prefer, true);
                JSONArray arr;
                String t = res == null ? "" : res.trim();
                if (t.isEmpty()) arr = new JSONArray();
                else if (t.startsWith("[")) arr = new JSONArray(t);
                else arr = new JSONArray().put(new JSONObject(t));
                deliver(cb, arr, null);
            } catch (Exception e) {
                deliver(cb, null, e.getMessage() == null ? "Network problem" : e.getMessage());
            }
        });
    }

    private static String http(String method, String path, String body, String prefer, boolean userAuth)
            throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(URL + path).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(10000);
            c.setReadTimeout(20000);
            c.setRequestProperty("apikey", ANON_KEY);
            String token = userAuth && accessToken != null ? accessToken : ANON_KEY;
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Accept", "application/json");
            if (prefer != null) c.setRequestProperty("Prefer", prefer);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                OutputStream os = c.getOutputStream();
                os.write(body.getBytes("UTF-8"));
                os.close();
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : readAll(in);
            if (code >= 400) throw new IOException(errorMessage(text, code));
            return text;
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toString("UTF-8");
    }

    private static String errorMessage(String text, int code) {
        try {
            JSONObject j = new JSONObject(text);
            for (String k : new String[]{"error_description", "msg", "message", "hint", "error"}) {
                String v = j.optString(k, "");
                if (!v.isEmpty()) return v;
            }
        } catch (Exception ignored) {
        }
        return "HTTP " + code;
    }

    private static <T> void deliver(final Callback<T> cb, final T v, final String err) {
        if (cb == null) return;
        MAIN.post(() -> cb.onResult(v, err));
    }

    // ==================== Edge Function ও ফাইল (R2) ====================
    /** Supabase Edge Function ডাকে (Family Book-এর Media.java যেভাবে করে) */
    public static void callFunction(final String name, final JSONObject body, final Callback<JSONObject> cb) {
        IO.execute(() -> {
            try {
                ensureFresh();
                String res = http("POST", "/functions/v1/" + name, body.toString(), null, true);
                deliver(cb, new JSONObject(res), null);
            } catch (Exception e) {
                deliver(cb, null, e.getMessage() == null ? "Network problem" : e.getMessage());
            }
        });
    }

    /** সাইন করা লিংকে ফাইল PUT করে (R2 আপলোড) */
    public static void putBytes(final String url, final byte[] data, final String contentType,
                                final Callback<Boolean> cb) {
        IO.execute(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setRequestMethod("PUT");
                c.setConnectTimeout(15000);
                c.setReadTimeout(60000);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", contentType);
                c.setFixedLengthStreamingMode(data.length);
                OutputStream os = c.getOutputStream();
                os.write(data);
                os.close();
                int code = c.getResponseCode();
                if (code >= 200 && code < 300) deliver(cb, true, null);
                else deliver(cb, false, "Upload failed (code " + code + ")");
            } catch (Exception e) {
                deliver(cb, false, "Network problem, please try again");
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    /** যেকোনো লিংক থেকে ফাইলের বাইট আনে */
    public static void fetchBytes(final String url, final Callback<byte[]> cb) {
        IO.execute(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(60000);
                int code = c.getResponseCode();
                if (code < 200 || code >= 300) {
                    deliver(cb, null, "HTTP " + code);
                    return;
                }
                InputStream in = c.getInputStream();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                deliver(cb, bos.toByteArray(), null);
            } catch (Exception e) {
                deliver(cb, null, "Network problem");
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    // ==================== সময় ====================
    /** Postgres timestamptz স্ট্রিং (2026-11-07T05:00:00.123+00:00) -> মিলিসেকেন্ড */
    public static long parseTime(String s) {
        if (s == null || s.length() < 19) return 0;
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            long t = f.parse(s.substring(0, 19)).getTime();
            int i = 19;
            if (i < s.length() && s.charAt(i) == '.') {
                int j = i + 1;
                while (j < s.length() && Character.isDigit(s.charAt(j))) j++;
                String frac = (s.substring(i + 1, j) + "000").substring(0, 3);
                t += Long.parseLong(frac);
                i = j;
            }
            if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
                int sign = s.charAt(i) == '+' ? 1 : -1;
                String[] hm = s.substring(i + 1).split(":");
                long off = Long.parseLong(hm[0]) * 3600_000L + (hm.length > 1 ? Long.parseLong(hm[1]) * 60_000L : 0);
                t -= sign * off;
            }
            return t;
        } catch (Exception e) {
            return 0;
        }
    }

    /** মিলিসেকেন্ড -> UTC ISO স্ট্রিং (ফিল্টার/লেখার জন্য) */
    public static String isoTime(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }
}
