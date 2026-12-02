package com.familychat.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * ডাকঘর থেকে নিজের মেসেজ তোলে (WhatsApp-এর মতো):
 *  ১) সার্ভারে আমার জন্য অপেক্ষা করা মেসেজ আনে
 *  ২) ছবি/ভয়েস/ভিডিও নামিয়ে ফোনে সেভ করে (অ্যাপের ভেতরে + ফাইল ম্যানেজারে)
 *  ৩) ফোনের ডেটাবেসে লেখে
 *  ৪) তারপর ack_messages() দিয়ে সার্ভার থেকে মেসেজ ও R2 ফাইল মুছে ফেলার ব্যবস্থা করে
 * অ্যাপ খোলা থাকলে ৩ সেকেন্ড পরপর চলে।
 * নতুন মেসেজ ফোনে সেভ হলে BadgeStore-এ না-পড়া সংখ্যা ১ করে বাড়ে (Family Book-এর লাল ডটের জন্য)।
 */
public final class Inbox {

    private static final long POLL_MS = 3000;
    private static final int MAX_FAILS = 3;
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Map<String, Integer> FAILS = new HashMap<>();

    private static Context app;
    private static boolean running = false, busy = false;

    private static final Runnable LOOP = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            poll();
            H.postDelayed(this, POLL_MS);
        }
    };

    private Inbox() {
    }

    public static void start(Context c) {
        app = c.getApplicationContext();
        if (running) return;
        running = true;
        H.post(LOOP);
    }

    public static void stop() {
        running = false;
        H.removeCallbacks(LOOP);
    }

    public static void pollNow() {
        if (running) poll();
    }

    /** নতুন একটা মেসেজ ফোনে সেভ হলো -> Family Book-এর ডটের সংখ্যা +১ (শুধু এখনকার লগইন অ্যাকাউন্টে) */
    private static void countNew(String me) {
        if (me != null && me.equals(Supa.uid())) BadgeStore.add(app, me, 1);
    }

    private static void poll() {
        final String me = Supa.uid();
        if (me == null || busy || app == null) return;
        busy = true;
        Supa.get(DbPaths.MESSAGES + "?senderid=neq." + me
                + "&select=id,chat_id,senderid,type,text,dur,time,media_key,media_removed&order=time.asc&limit=20", (arr, err) -> {
            if (err != null || arr.length() == 0) {
                busy = false;
                return;
            }
            List<JSONObject> rows = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) rows.add(arr.optJSONObject(i));
            next(me, rows, 0, new ArrayList<>(), new boolean[]{false});
        });
    }

    private static void next(final String me, final List<JSONObject> rows, final int i,
                             final List<String> acks, final boolean[] changed) {
        if (i >= rows.size()) {
            finish(rows.size(), acks, changed[0]);
            return;
        }
        final JSONObject o = rows.get(i);
        final Message m = Message.from(o);
        // ৩০ দিনে সার্ভার থেকে ছবি/ভয়েস মুছে গেছে: মেসেজ থাকবে, মিডিয়ার জায়গায় "মুছে ফেলা" লেখা দেখাবে
        if (o.optBoolean("media_removed", false)) {
            m.text = "🚫 " + ("image".equals(m.type) ? "Photo" : "video".equals(m.type) ? "Video" : "Voice message") + " expired";
            m.type = "text";
        }
        final String chatId = o.optString("chat_id");
        final String other = m.senderId;
        final String key = o.isNull("media_key") ? null : o.optString("media_key", null);
        final ChatStore store = ChatStore.of(app);

        if (store.has(m.id)) {          // আগেই ফোনে আছে, শুধু সার্ভার থেকে মোছা বাকি
            acks.add(m.id);
            next(me, rows, i + 1, acks, changed);
            return;
        }
        if (key == null || key.isEmpty() || "text".equals(m.type)) {
            if (store.insert(m, chatId, other, null)) {
                changed[0] = true;
                countNew(me);
            }
            acks.add(m.id);
            next(me, rows, i + 1, acks, changed);
            return;
        }
        // ছবি/ভয়েস: নামাও -> ফোনে সেভ -> ডেটাবেস
        R2.readUrl(key, (url, err) -> {
            if (url == null) {
                fail(me, rows, i, acks, changed, m, chatId, other);
                return;
            }
            Supa.fetchBytes(url, (bytes, err2) -> {
                if (bytes == null) {
                    fail(me, rows, i, acks, changed, m, chatId, other);
                    return;
                }
                IO.execute(() -> {
                    String ext = "image".equals(m.type) ? "jpg" : "video".equals(m.type) ? "mp4" : "m4a";
                    File f = MediaUtil.privateFile(app, m.id, ext);
                    boolean ok = MediaUtil.bytesToFile(bytes, f);
                    if (ok) {
                        if ("image".equals(m.type)) {
                            MediaUtil.saveImage(app, bytes, "FamilyChat_" + m.id + ".jpg", false);
                        } else if ("video".equals(m.type)) {
                            MediaUtil.saveVideo(app, f, "FamilyChat_" + m.id + ".mp4", false);
                        } else {
                            MediaUtil.saveAudio(app, f, "FamilyChat_voice_" + m.id + ".m4a", false);
                        }
                    }
                    final boolean saved = ok;
                    H.post(() -> {
                        if (!saved) {
                            fail(me, rows, i, acks, changed, m, chatId, other);
                            return;
                        }
                        if (store.insert(m, chatId, other, f.getAbsolutePath())) {
                            changed[0] = true;
                            countNew(me);
                        }
                        acks.add(m.id);
                        next(me, rows, i + 1, acks, changed);
                    });
                });
            });
        });
    }

    /** নামানো ব্যর্থ: পরের পোলে আবার চেষ্টা; বারবার ব্যর্থ হলে ফাইল ছাড়াই রেখে সার্ভার থেকে সরানো */
    private static void fail(String me, List<JSONObject> rows, int i, List<String> acks,
                             boolean[] changed, Message m, String chatId, String other) {
        int n = FAILS.containsKey(m.id) ? FAILS.get(m.id) + 1 : 1;
        FAILS.put(m.id, n);
        if (n >= MAX_FAILS) {
            if (ChatStore.of(app).insert(m, chatId, other, null)) {
                changed[0] = true;
                countNew(me);
            }
            acks.add(m.id);
        }
        next(me, rows, i + 1, acks, changed);
    }

    private static void finish(final int fetched, List<String> acks, boolean changed) {
        if (changed) ChatStore.notifyChanged();
        if (acks.isEmpty()) {
            busy = false;
            return;
        }
        try {
            JSONArray ids = new JSONArray();
            for (String id : acks) ids.put(id);
            Supa.rpc("ack_messages", new JSONObject().put("ids", ids), (r, err) -> {
                busy = false;
                if (err == null && fetched >= 20) pollNow();   // আরও থাকতে পারে
            });
        } catch (Exception e) {
            busy = false;
        }
    }
}
