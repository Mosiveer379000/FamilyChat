package com.familychat.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;

import org.json.JSONObject;

import java.io.File;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * পাঠানোর অপেক্ষায় থাকা মেসেজ (নেট নেই, আবার কাছে ব্লুটুথ লিংকও নেই)।
 * মেসেজ ChatStore-এ থাকে আর outbox টেবিলে "অপেক্ষায়" চিহ্ন পায়; চ্যাটে "⏳ পাঠানোর অপেক্ষায়" দেখায়।
 * flush() চলে যখন:
 *   - ওই ব্যক্তির সাথে ব্লুটুথ লিংক তৈরি হয়    -> ব্লুটুথে যায়
 *   - নেট ফেরে / অ্যাপ খোলে / চ্যাট খোলে        -> আগের মতো সার্ভারে যায়
 * দুই পথে একই মেসেজ দুবার গেলেও গ্রহীতা id দেখে একবারই রাখে।
 */
final class Outbox {

    private static final int MAX_TRIES = 5;   // নেট আছে অথচ সার্ভার বারবার ফেরত দিলে (যেমন প্রাইভেসি) বাদ
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Set<String> BUSY = new HashSet<>();   // এখন সার্ভারে যাচ্ছে এমন id

    private Outbox() {
    }

    static boolean online(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Throwable e) {
            return false;
        }
    }

    /** মেসেজ অপেক্ষায় রাখো (ChatStore-এ আগেই থাকতে হবে) */
    static void hold(Context c, Message m) {
        ChatStore.of(c).queue(m.id);
        ChatStore.notifyChanged();
    }

    /** অপেক্ষায় থাকা সব মেসেজ যেভাবে পারে পাঠায়। যতবার খুশি ডাকা যায়। */
    static void flush(final Context c) {
        final Context app = c.getApplicationContext();
        if (Supa.uid() == null) return;
        IO.execute(() -> {
            ChatStore st = ChatStore.of(app);
            String me = Supa.uid();
            for (ChatStore.Queued q : st.queued()) {
                if (me == null || !me.equals(q.m.senderId)) continue;
                File f = q.file == null ? null : new File(q.file);
                if (BlueConnection.isLinked(q.other)) {
                    BlueConnection.send(q.other, q.m, f);        // ACK আসলে অপেক্ষা-চিহ্ন উঠে যাবে
                } else if (online(app)) {
                    toServer(app, st, q, f);
                }
            }
        });
    }

    private static void toServer(final Context app, final ChatStore st, final ChatStore.Queued q, File f) {
        synchronized (BUSY) {
            if (!BUSY.add(q.m.id)) return;
        }
        final Message m = q.m;
        if ("text".equals(m.type)) {
            post(app, st, q, null);
            return;
        }
        byte[] bytes = f == null ? null : MediaUtil.fileToBytes(f);
        if (bytes == null) {                      // ফাইল হারিয়ে গেছে: আর পাঠানো যাবে না
            fail(app, st, q, true);
            return;
        }
        String ext = "image".equals(m.type) ? "jpg" : "video".equals(m.type) ? "mp4" : "m4a";
        String mime = "image".equals(m.type) ? "image/jpeg" : "video".equals(m.type) ? "video/mp4" : "audio/mp4";
        R2.upload(bytes, m.id + "." + ext, mime, (key, err) -> {
            if (key == null) fail(app, st, q, false);
            else post(app, st, q, key);
        });
    }

    private static void post(final Context app, final ChatStore st, final ChatStore.Queued q, String mediaKey) {
        final Message m = q.m;
        try {
            JSONObject row = new JSONObject()
                    .put("id", m.id)
                    .put("chat_id", q.chatId)
                    .put("senderid", m.senderId)
                    .put("type", m.type)
                    .put("time", m.time);
            if (!m.text.isEmpty()) row.put("text", m.text);
            if (m.dur > 0) row.put("dur", m.dur);
            if (mediaKey != null) row.put("media_key", mediaKey);
            Supa.insert(DbPaths.MESSAGES, row, (r, err) -> {
                if (err == null) {
                    done(st, m.id);
                } else if (err.toLowerCase().contains("duplicate") || err.contains("23505")) {
                    done(st, m.id);               // আগেই গেছে
                } else {
                    fail(app, st, q, false);
                }
            });
        } catch (Exception e) {
            fail(app, st, q, false);
        }
    }

    private static void done(ChatStore st, String id) {
        synchronized (BUSY) {
            BUSY.remove(id);
        }
        st.unqueue(id);
        ChatStore.notifyChanged();
    }

    private static void fail(Context app, ChatStore st, ChatStore.Queued q, boolean permanent) {
        synchronized (BUSY) {
            BUSY.remove(q.m.id);
        }
        // নেট কেটে গেলে ব্যর্থ হওয়া স্বাভাবিক: অপেক্ষায় থাকবে। নেট থাকা অবস্থায় বারবার ব্যর্থ হলে ছেড়ে দিই
        if (permanent || (online(app) && st.bumpTries(q.m.id) >= MAX_TRIES)) {
            st.delete(q.m.id);
            ChatStore.notifyChanged();
        }
    }
}
